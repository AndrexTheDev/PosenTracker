#!/usr/bin/env python3
"""PosenTracker weather proxy — reference implementation (stdlib only).

The Android app never talks to a paid weather API directly and never
contains API keys. It calls this proxy instead:

    GET /weather?lat={lat}&lon={lon}&provider={weatherapi|openweathermap}

The proxy injects the provider key server-side, forwards the provider's
raw JSON response unchanged, caches it for 30 minutes per rounded
coordinate, and rate-limits per client IP. Coordinates are not persisted;
access logs exclude the query string (see Handler.log_message).

Configuration (environment variables):
    WEATHERAPI_KEY          API key for WeatherAPI.com   (provider=weatherapi)
    OPENWEATHERMAP_KEY      API key for OpenWeatherMap   (provider=openweathermap)
    PORT                    listen port (default 8787)
    PROXY_RATE_LIMIT_PER_MIN  requests per IP per minute (default 60)

Run:  WEATHERAPI_KEY=... python3 proxy.py
Always terminate TLS in front of this process (reverse proxy / platform
ingress) — the app expects HTTPS endpoints in production.
"""

import json
import os
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

CACHE_TTL_S = 30 * 60

# Provider upstream templates. Mutable on purpose: tests monkey-patch the
# URL template to point at a local fake upstream.
PROVIDERS = {
    "weatherapi": {
        "url": "https://api.weatherapi.com/v1/forecast.json?key={key}&q={lat},{lon}&days=3&aqi=no",
        "key_env": "WEATHERAPI_KEY",
    },
    "openweathermap": {
        "url": "https://api.openweathermap.org/data/2.5/weather?lat={lat}&lon={lon}&appid={key}&units=metric",
        "key_env": "OPENWEATHERMAP_KEY",
    },
}


def cache_key(provider: str, lat: float, lon: float) -> tuple:
    """Cache bucket per provider + coordinates rounded to 3 decimal places."""
    return (provider, f"{lat:.3f}", f"{lon:.3f}")


def upstream_url(provider: str, lat: float, lon: float, api_key: str) -> str:
    return PROVIDERS[provider]["url"].format(key=api_key, lat=lat, lon=lon)


class RateLimiter:
    """Sliding-window limiter: at most `limit` requests per `window_s` per IP."""

    def __init__(self, limit_per_minute: int, window_s: float = 60.0):
        self.limit = limit_per_minute
        self.window_s = window_s
        self._hits = {}
        self._lock = threading.Lock()

    def allow(self, ip: str, now: float = None) -> bool:
        now = time.monotonic() if now is None else now
        with self._lock:
            bucket = self._hits.setdefault(ip, deque())
            while bucket and bucket[0] <= now - self.window_s:
                bucket.popleft()
            if len(bucket) >= self.limit:
                return False
            bucket.append(now)
            return True


class _Cache:
    def __init__(self, ttl_s: float = CACHE_TTL_S):
        self.ttl_s = ttl_s
        self._store = {}
        self._lock = threading.Lock()

    def get(self, key):
        with self._lock:
            entry = self._store.get(key)
            if entry is None:
                return None
            expires_at, body, content_type = entry
            if time.monotonic() > expires_at:
                del self._store[key]
                return None
            return body, content_type

    def put(self, key, body: bytes, content_type: str):
        with self._lock:
            self._store[key] = (time.monotonic() + self.ttl_s, body, content_type)


CACHE = _Cache()
RATE_LIMITER = RateLimiter(int(os.environ.get("PROXY_RATE_LIMIT_PER_MIN", "60")))


class Handler(BaseHTTPRequestHandler):
    server_version = "PosenTrackerWeatherProxy/1.0"

    # --- helpers ---------------------------------------------------------
    def _send(self, status: int, body: bytes, content_type="application/json", extra=None):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        for name, value in (extra or {}).items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(body)

    def _send_json(self, status: int, payload: dict, extra=None):
        self._send(status, json.dumps(payload).encode("utf-8"), extra=extra)

    def log_message(self, format, *args):  # noqa: A002 - stdlib signature
        # Privacy: log method + path WITHOUT query string (no coordinates).
        path = urllib.parse.urlsplit(self.path).path
        code = args[1] if len(args) > 1 else "?"
        self.stderr_line(f"{self.command} {path} -> {code}")

    def stderr_line(self, line):
        import sys

        sys.stderr.write(line + "\n")

    # --- routing ---------------------------------------------------------
    def do_GET(self):
        parsed = urllib.parse.urlsplit(self.path)
        if parsed.path == "/healthz":
            self._send_json(200, {"status": "ok"})
            return
        if parsed.path != "/weather":
            self._send_json(404, {"error": "not found"})
            return

        client_ip = self.client_address[0] if self.client_address else "unknown"
        if not RATE_LIMITER.allow(client_ip):
            self._send_json(429, {"error": "rate limited"}, extra={"Retry-After": "60"})
            return

        params = urllib.parse.parse_qs(parsed.query)

        def first(name):
            values = params.get(name)
            return values[0] if values else None

        provider = first("provider") or "weatherapi"
        if provider not in PROVIDERS:
            self._send_json(400, {"error": f"unsupported provider: {provider}"})
            return
        try:
            lat = float(first("lat"))
            lon = float(first("lon"))
        except (TypeError, ValueError):
            self._send_json(400, {"error": "lat/lon query parameters must be numbers"})
            return
        if not (-90.0 <= lat <= 90.0 and -180.0 <= lon <= 180.0):
            self._send_json(400, {"error": "lat/lon out of range"})
            return

        key_cache = cache_key(provider, lat, lon)
        cached = CACHE.get(key_cache)
        if cached is not None:
            body, content_type = cached
            self._send(200, body, content_type=content_type, extra={"X-Cache": "HIT"})
            return

        api_key = os.environ.get(PROVIDERS[provider]["key_env"], "")
        if not api_key:
            self._send_json(503, {"error": f"provider {provider} not configured"})
            return

        url = upstream_url(provider, lat, lon, api_key)
        request = urllib.request.Request(url, headers={"User-Agent": self.server_version})
        try:
            with urllib.request.urlopen(request, timeout=10) as response:
                body = response.read()
                content_type = response.headers.get_content_type()
        except urllib.error.HTTPError as err:
            # Pass provider errors (incl. 429 + Retry-After) through unchanged.
            body = err.read() if err.fp else b""
            extra = {"X-Cache": "MISS"}
            retry_after = err.headers.get("Retry-After") if err.headers else None
            if retry_after:
                extra["Retry-After"] = retry_after
            self._send(err.code, body, extra=extra)
            return
        except (urllib.error.URLError, TimeoutError, OSError):
            self._send_json(502, {"error": "upstream unavailable"}, extra={"Retry-After": "30"})
            return

        CACHE.put(key_cache, body, content_type)
        self._send(200, body, content_type=content_type, extra={"X-Cache": "MISS"})

    def _method_not_allowed(self):
        self._send_json(405, {"error": "method not allowed"})

    do_POST = _method_not_allowed
    do_PUT = _method_not_allowed
    do_DELETE = _method_not_allowed
    do_PATCH = _method_not_allowed


def make_server(host: str, port: int) -> ThreadingHTTPServer:
    server = ThreadingHTTPServer((host, port), Handler)
    server.daemon_threads = True
    return server


def main():
    port = int(os.environ.get("PORT", "8787"))
    server = make_server("0.0.0.0", port)
    print(f"PosenTracker weather proxy listening on 0.0.0.0:{port}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        server.shutdown()


if __name__ == "__main__":
    main()
