"""Tests for the PosenTracker weather proxy (stdlib unittest).

Spins up a fake upstream provider and the real proxy on ephemeral ports.
Run: python3 -m unittest discover -s server/weather-proxy -v
"""

import http.client
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import proxy as proxy_module

UPSTREAM_BODY = b'{"current":{"temp_c":18.5,"pressure_mb":1015.0,"wind_kph":10.0}}'


class FakeUpstreamHandler(BaseHTTPRequestHandler):
    requests = 0
    next_status = 200
    next_retry_after = None

    def do_GET(self):
        type(self).requests += 1
        body = UPSTREAM_BODY if type(self).next_status == 200 else b'{"error":"upstream"}'
        self.send_response(type(self).next_status)
        self.send_header("Content-Type", "application/json")
        if type(self).next_retry_after:
            self.send_header("Retry-After", type(self).next_retry_after)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


def start_server(handler):
    server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    server.daemon_threads = True
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server


class ProxyTestCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.upstream = start_server(FakeUpstreamHandler)
        upstream_port = cls.upstream.server_address[1]
        # Point the (mutable) provider template at the fake upstream.
        cls._orig_url = proxy_module.PROVIDERS["weatherapi"]["url"]
        proxy_module.PROVIDERS["weatherapi"]["url"] = (
            f"http://127.0.0.1:{upstream_port}/forecast?key={{key}}&q={{lat}},{{lon}}"
        )
        cls.proxy = start_server(proxy_module.Handler)
        cls.port = cls.proxy.server_address[1]
        # Silence proxy access logs during tests.
        proxy_module.Handler.log_message = lambda self, *a: None

    @classmethod
    def tearDownClass(cls):
        cls.proxy.shutdown()
        cls.upstream.shutdown()
        proxy_module.PROVIDERS["weatherapi"]["url"] = cls._orig_url

    def setUp(self):
        FakeUpstreamHandler.requests = 0
        FakeUpstreamHandler.next_status = 200
        FakeUpstreamHandler.next_retry_after = None
        proxy_module.CACHE = proxy_module._Cache()
        proxy_module.RATE_LIMITER = proxy_module.RateLimiter(10_000)
        import os

        os.environ["WEATHERAPI_KEY"] = "test-key"

    def request(self, method, path):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            conn.request(method, path)
            resp = conn.getresponse()
            body = resp.read()
            headers = {k.lower(): v for k, v in resp.getheaders()}
            return resp.status, headers, body
        finally:
            conn.close()

    def get(self, path):
        status, headers, body = self.request("GET", path)
        return status, headers.get("x-cache"), headers.get("retry-after"), body

    def test_healthz(self):
        status, _, _, body = self.get("/healthz")
        self.assertEqual(status, 200)
        self.assertIn(b'"ok"', body)

    def test_forwards_and_caches(self):
        status, cache_header, _, body = self.get("/weather?lat=52.52&lon=13.405&provider=weatherapi")
        self.assertEqual(status, 200)
        self.assertEqual(body, UPSTREAM_BODY)
        self.assertEqual(cache_header, "MISS")
        self.assertEqual(FakeUpstreamHandler.requests, 1)

        status, cache_header, _, body = self.get("/weather?lat=52.52&lon=13.405&provider=weatherapi")
        self.assertEqual(status, 200)
        self.assertEqual(cache_header, "HIT")
        self.assertEqual(FakeUpstreamHandler.requests, 1)  # served from proxy cache

    def test_bad_params_return_400(self):
        self.assertEqual(self.get("/weather?lat=abc&lon=13.4")[0], 400)
        self.assertEqual(self.get("/weather?lat=52.5")[0], 400)  # missing lon
        self.assertEqual(self.get("/weather?lat=52.5&lon=13.4&provider=nope")[0], 400)
        self.assertEqual(self.get("/weather?lat=999&lon=13.4")[0], 400)
        self.assertEqual(FakeUpstreamHandler.requests, 0)

    def test_upstream_429_is_passed_through_with_retry_after(self):
        FakeUpstreamHandler.next_status = 429
        FakeUpstreamHandler.next_retry_after = "7"
        status, _, retry_after, _ = self.get("/weather?lat=1.0&lon=2.0&provider=weatherapi")
        self.assertEqual(status, 429)
        self.assertEqual(retry_after, "7")

    def test_unknown_path_404(self):
        self.assertEqual(self.get("/nope")[0], 404)

    def test_write_methods_return_405(self):
        for method in ("POST", "PUT", "DELETE", "PATCH"):
            status, _, _ = self.request(method, "/weather?lat=52.5&lon=13.4")
            self.assertEqual(status, 405, method)
        self.assertEqual(FakeUpstreamHandler.requests, 0)

    def test_missing_provider_key_returns_503(self):
        import os

        saved = os.environ.pop("WEATHERAPI_KEY", None)
        try:
            status, _, _, _ = self.get("/weather?lat=52.5&lon=13.4&provider=weatherapi")
            self.assertEqual(status, 503)
        finally:
            if saved is not None:
                os.environ["WEATHERAPI_KEY"] = saved

    def test_rate_limit_over_http_returns_429(self):
        proxy_module.RATE_LIMITER = proxy_module.RateLimiter(2)
        self.assertEqual(self.get("/weather?lat=10.0&lon=10.0")[0], 200)
        self.assertEqual(self.get("/weather?lat=11.0&lon=11.0")[0], 200)
        status, _, retry_after, _ = self.get("/weather?lat=12.0&lon=12.0")
        self.assertEqual(status, 429)
        self.assertEqual(retry_after, "60")

    def test_upstream_connection_failure_returns_502(self):
        import socket

        sock = socket.socket()
        sock.bind(("127.0.0.1", 0))
        closed_port = sock.getsockname()[1]
        sock.close()
        orig = proxy_module.PROVIDERS["weatherapi"]["url"]
        proxy_module.PROVIDERS["weatherapi"]["url"] = (
            f"http://127.0.0.1:{closed_port}/forecast?key={{key}}&q={{lat}},{{lon}}"
        )
        try:
            status, _, retry_after, _ = self.get("/weather?lat=3.0&lon=4.0&provider=weatherapi")
            self.assertEqual(status, 502)
            self.assertEqual(retry_after, "30")
        finally:
            proxy_module.PROVIDERS["weatherapi"]["url"] = orig

    def test_upstream_500_passed_through_and_not_cached(self):
        FakeUpstreamHandler.next_status = 500
        status, cache_header, _, body = self.get("/weather?lat=7.0&lon=8.0&provider=weatherapi")
        self.assertEqual(status, 500)
        self.assertEqual(cache_header, "MISS")
        self.assertEqual(body, b'{"error":"upstream"}')
        # Error responses must not be cached: the retry hits upstream again.
        self.assertEqual(self.get("/weather?lat=7.0&lon=8.0&provider=weatherapi")[0], 500)
        self.assertEqual(FakeUpstreamHandler.requests, 2)

    def test_cache_rounding_over_http(self):
        s1, h1, _, _ = self.get("/weather?lat=52.5204&lon=13.40496&provider=weatherapi")
        s2, h2, _, _ = self.get("/weather?lat=52.5201&lon=13.40504&provider=weatherapi")
        self.assertEqual((s1, s2), (200, 200))
        self.assertEqual((h1, h2), ("MISS", "HIT"))  # same 3-decimal bucket
        self.assertEqual(FakeUpstreamHandler.requests, 1)

    def test_coordinate_boundaries(self):
        self.assertEqual(self.get("/weather?lat=90&lon=180")[0], 200)
        self.assertEqual(self.get("/weather?lat=-90&lon=-180")[0], 200)
        self.assertEqual(self.get("/weather?lat=90.0001&lon=0")[0], 400)
        self.assertEqual(self.get("/weather?lat=0&lon=-180.0001")[0], 400)

    def test_duplicate_params_use_first_value(self):
        status, _, _, _ = self.get("/weather?lat=52.5&lat=1.0&lon=13.4")
        self.assertEqual(status, 200)
        self.assertEqual(FakeUpstreamHandler.requests, 1)


class RateLimiterTest(unittest.TestCase):
    def test_allows_up_to_limit_then_blocks(self):
        limiter = proxy_module.RateLimiter(3)
        self.assertTrue(limiter.allow("1.2.3.4", now=100.0))
        self.assertTrue(limiter.allow("1.2.3.4", now=100.0))
        self.assertTrue(limiter.allow("1.2.3.4", now=100.0))
        self.assertFalse(limiter.allow("1.2.3.4", now=100.0))
        # Other IPs are independent.
        self.assertTrue(limiter.allow("5.6.7.8", now=100.0))
        # Window slides: after 61s the earliest hits expire.
        self.assertTrue(limiter.allow("1.2.3.4", now=161.0))


class CacheTest(unittest.TestCase):
    def test_ttl_expiry(self):
        import time

        cache = proxy_module._Cache(ttl_s=0.05)
        key = ("weatherapi", "1.000", "2.000")
        cache.put(key, b"{}", "application/json")
        self.assertIsNotNone(cache.get(key))
        time.sleep(0.07)
        self.assertIsNone(cache.get(key))


class HelpersTest(unittest.TestCase):
    def test_cache_key_rounds_to_3_decimals(self):
        self.assertEqual(
            proxy_module.cache_key("weatherapi", 52.52001, 13.4049),
            ("weatherapi", "52.520", "13.405"),
        )

    def test_upstream_url_template(self):
        url = proxy_module.upstream_url("weatherapi", 52.52, 13.405, "KEY")
        self.assertIn("key=KEY", url)
        self.assertIn("q=52.52,13.405", url)


if __name__ == "__main__":
    unittest.main()
