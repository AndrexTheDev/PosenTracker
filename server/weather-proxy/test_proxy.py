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

    def get(self, path):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            conn.request("GET", path)
            resp = conn.getresponse()
            body = resp.read()
            return resp.status, resp.getheader("X-Cache"), resp.getheader("Retry-After"), body
        finally:
            conn.close()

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
