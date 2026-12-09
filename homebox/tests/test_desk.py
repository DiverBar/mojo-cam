# SPDX-License-Identifier: GPL-3.0-or-later
import http.client
import json
import os
import socket
import sys
import tempfile
import threading
import time
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from desk import make_server  # noqa: E402


class DeskTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.state = os.path.join(self.tmp.name, "address.json")
        self.queue = os.path.join(self.tmp.name, "queue")
        self.fetched = os.path.join(self.tmp.name, "fetched")
        os.mkdir(self.queue)
        os.mkdir(self.fetched)
        self.server = make_server(("127.0.0.1", 0), self.state, self.queue, self.fetched,
                                  max_connections=4, deadline=1.0, allowed=("127.0.0.1", "127.0.0.1"))
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.addCleanup(self.stop)

    def stop(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(5)

    def known(self):
        with open(self.state, "w") as f:
            json.dump({"address": "81.2.69.142", "changed": 1, "checked": 2}, f)

    def request(self, method, path, headers=None, body=None):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            c.request(method, path, body=body, headers=headers or {})
            r = c.getresponse()
            return r.status, r.read()
        finally:
            c.close()

    def test_address_ok(self):
        self.known()
        status, body = self.request("GET", "/address")
        self.assertEqual((status, body), (200, b"81.2.69.142"))
        self.assertTrue(os.path.exists(os.path.join(self.fetched, "127.0.0.1")))

    def test_address_unknown(self):
        self.assertEqual(self.request("GET", "/address")[0], 503)
        with open(self.state, "w") as f:
            f.write("{corrupt")
        self.assertEqual(self.request("GET", "/address")[0], 503)

    def test_forget_queues_caller(self):
        self.assertEqual(self.request("POST", "/forget")[0], 202)
        p = os.path.join(self.queue, "127.0.0.1")
        self.assertTrue(os.path.exists(p))
        self.assertEqual(os.path.getsize(p), 0)

    def test_forget_with_body_refused(self):
        self.assertEqual(self.request("POST", "/forget", body=b"x=1")[0], 400)
        self.assertEqual(os.listdir(self.queue), [])

    def test_forget_ignores_names(self):
        self.assertEqual(self.request("POST", "/forget?name=other")[0], 404)
        self.assertEqual(os.listdir(self.queue), [])

    def test_other_path(self):
        self.assertEqual(self.request("GET", "/nope")[0], 404)
        self.assertEqual(self.request("GET", "/address?x=1")[0], 404)

    def test_put(self):
        self.assertEqual(self.request("PUT", "/forget")[0], 405)
        self.assertEqual(os.listdir(self.queue), [])

    def test_big_headers(self):
        try:
            status, _ = self.request("POST", "/forget", headers={"X-Big": "a" * 1100})
            self.assertEqual(status, 400)
        except (http.client.HTTPException, OSError):
            pass
        self.assertEqual(os.listdir(self.queue), [])

    def test_slow_client_does_not_block(self):
        self.known()
        s = socket.create_connection(("127.0.0.1", self.port))
        self.addCleanup(s.close)
        t = time.time()
        self.assertEqual(self.request("GET", "/address")[0], 200)
        self.assertLess(time.time() - t, 2)

    def closed_promptly(self, s, wait=2.0):
        """True if the server closes (or resets) this socket within `wait` s."""
        s.settimeout(wait)
        try:
            while True:
                if s.recv(4096) == b"":
                    return True
        except (ConnectionError, BrokenPipeError):
            return True
        except socket.timeout:
            return False

    def test_connection_cap(self):
        self.known()
        slow = [socket.create_connection(("127.0.0.1", self.port)) for _ in range(4)]
        for s in slow:
            self.addCleanup(s.close)
        time.sleep(0.3)  # let the server accept all four
        extra = socket.create_connection(("127.0.0.1", self.port))
        self.addCleanup(extra.close)
        self.assertTrue(self.closed_promptly(extra, 0.8))
        for s in slow:
            s.close()
        deadline = time.time() + 4
        status = None
        while time.time() < deadline and status != 200:
            try:
                status = self.request("GET", "/address")[0]
            except (http.client.HTTPException, OSError):
                time.sleep(0.1)
        self.assertEqual(status, 200)

    def test_huge_headers_cut_off(self):
        s = socket.create_connection(("127.0.0.1", self.port))
        self.addCleanup(s.close)
        t = time.time()
        try:
            s.sendall(b"POST /forget HTTP/1.1\r\n" + b"X-A: " + b"a" * 1_000_000 + b"\r\n\r\n")
        except OSError:
            pass
        self.assertTrue(self.closed_promptly(s, 2.0))
        self.assertLess(time.time() - t, 2.5)
        self.assertEqual(os.listdir(self.queue), [])

    def test_many_small_headers_cut_off(self):
        s = socket.create_connection(("127.0.0.1", self.port))
        self.addCleanup(s.close)
        try:
            s.sendall(b"POST /forget HTTP/1.1\r\n" + b"X: y\r\n" * 600 + b"\r\n")
        except OSError:
            pass
        self.assertTrue(self.closed_promptly(s, 2.0))
        self.assertEqual(os.listdir(self.queue), [])

    def test_trickle_disconnected_by_deadline(self):
        s = socket.create_connection(("127.0.0.1", self.port))
        self.addCleanup(s.close)
        data = b"POST /forget HTTP/1.1\r\nX-Slow: " + b"a" * 200
        t = time.time()
        closed = False
        for b in data:
            try:
                s.sendall(bytes([b]))
                s.settimeout(0.1)
                if s.recv(100) == b"":
                    closed = True
                    break
            except socket.timeout:
                pass
            except OSError:
                closed = True
                break
        self.assertTrue(closed)
        self.assertLess(time.time() - t, 3.5)
        self.assertEqual(os.listdir(self.queue), [])


class OutsiderTests(unittest.TestCase):
    """A sender outside the phones' tunnel addresses (10.8.0.2-10.8.0.254 by default) is refused; no file is touched."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.state = os.path.join(self.tmp.name, "address.json")
        self.queue = os.path.join(self.tmp.name, "queue")
        self.fetched = os.path.join(self.tmp.name, "fetched")
        os.mkdir(self.queue)
        os.mkdir(self.fetched)
        with open(self.state, "w") as f:
            json.dump({"address": "81.2.69.142", "changed": 1, "checked": 2}, f)
        # Default allowed range: 127.0.0.1 is outside it, like a home-Wi-Fi device routed to the tunnel subnet.
        self.server = make_server(("127.0.0.1", 0), self.state, self.queue, self.fetched, deadline=1.0)
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.addCleanup(self.stop)

    def stop(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(5)

    def request(self, method, path):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            c.request(method, path)
            r = c.getresponse()
            return r.status, r.read()
        finally:
            c.close()

    def test_address_refused_and_not_marked(self):
        status, body = self.request("GET", "/address")
        self.assertNotEqual(status, 200)
        self.assertNotIn(b"81.2.69.142", body)
        self.assertEqual(os.listdir(self.fetched), [])

    def test_forget_refused_and_not_queued(self):
        self.assertNotEqual(self.request("POST", "/forget")[0], 202)
        self.assertEqual(os.listdir(self.queue), [])


class AllowedRangeTests(unittest.TestCase):
    def test_default_is_the_phones_tunnel_range(self):
        from desk import in_range, PHONES
        self.assertEqual(PHONES, ("10.8.0.2", "10.8.0.254"))
        for ok in ("10.8.0.2", "10.8.0.100", "10.8.0.254"):
            self.assertTrue(in_range(ok, PHONES), ok)
        for bad in ("10.8.0.1", "10.8.0.255", "10.8.0.0", "10.8.1.2", "192.168.0.42", "127.0.0.1", "::1", "junk"):
            self.assertFalse(in_range(bad, PHONES), bad)


if __name__ == "__main__":
    unittest.main()
