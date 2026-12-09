# SPDX-License-Identifier: GPL-3.0-or-later
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
import socket  # noqa: E402
import ssl  # noqa: E402
import address  # noqa: E402
from address import SITES, agreed_address, agreed_at, is_public_ipv4, update  # noqa: E402


def fetcher(*answers):
    it = iter(answers)
    return lambda url: next(it)


class AgreedTests(unittest.TestCase):
    def test_doc_range_not_public(self): self.assertIsNone(agreed_address(["203.0.113.9\n", "203.0.113.9"]))
    def test_agree_public(self): self.assertEqual(agreed_address(["81.2.69.142", "81.2.69.142\n"]), "81.2.69.142")
    def test_disagree(self): self.assertIsNone(agreed_address(["81.2.69.142", "81.2.69.143"]))
    def test_one_missing(self): self.assertIsNone(agreed_address(["81.2.69.142", None]))
    def test_private(self): self.assertIsNone(agreed_address(["10.20.30.40", "10.20.30.40"]))
    def test_cgnat(self): self.assertFalse(is_public_ipv4("100.64.3.4"))
    def test_ipv6(self): self.assertIsNone(agreed_address(["2001:db8::1", "2001:db8::1"]))
    def test_junk(self): self.assertIsNone(agreed_address(["<html>", "<html>"]))
    def test_three_answers(self): self.assertIsNone(agreed_address(["81.2.69.142"] * 3))


class UpdateTests(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.path = os.path.join(self.dir.name, "address.json")

    def write(self, d):
        with open(self.path, "w") as f:
            json.dump(d, f)

    def read(self):
        with open(self.path) as f:
            return json.load(f)

    def test_update_keeps_old_on_disagree(self):
        self.write({"address": "81.2.69.142", "changed": 100, "checked": 100, "agreed": 100})
        self.assertFalse(update(self.path, fetcher("81.2.69.142", "81.2.69.143"), 500))
        self.assertEqual(self.read(), {"address": "81.2.69.142", "changed": 100, "checked": 500, "agreed": 100})

    def test_update_reports_change(self):
        self.write({"address": "81.2.69.142", "changed": 100, "checked": 100})
        self.assertTrue(update(self.path, fetcher("81.2.69.200", "81.2.69.200"), 500))
        self.assertEqual(self.read(), {"address": "81.2.69.200", "changed": 500, "checked": 500, "agreed": 500})

    def test_update_same_address(self):
        self.write({"address": "81.2.69.142", "changed": 100, "checked": 100})
        self.assertFalse(update(self.path, fetcher("81.2.69.142", "81.2.69.142"), 500))
        self.assertEqual(self.read(), {"address": "81.2.69.142", "changed": 100, "checked": 500, "agreed": 500})

    def test_update_first_time(self):
        self.assertTrue(update(self.path, fetcher("81.2.69.142", "81.2.69.142"), 500))
        self.assertEqual(self.read(), {"address": "81.2.69.142", "changed": 500, "checked": 500, "agreed": 500})

    def test_no_file_and_no_agreement_writes_nothing(self):
        self.assertFalse(update(self.path, fetcher("81.2.69.142", None), 500))
        self.assertFalse(os.path.exists(self.path))

    def test_fetch_exception_is_a_miss(self):
        def boom(url):
            raise OSError("down")
        self.assertFalse(update(self.path, boom, 500))

    def test_old_file_without_agreed_keeps_working(self):
        self.write({"address": "81.2.69.142", "changed": 100, "checked": 300})
        self.assertFalse(update(self.path, fetcher("81.2.69.142", None), 500))
        self.assertEqual(self.read(), {"address": "81.2.69.142", "changed": 100, "checked": 500})
        self.assertEqual(agreed_at(self.read()), 100)   # old file: the last change is the last sure agreement
        self.assertFalse(update(self.path, fetcher("81.2.69.142", "81.2.69.142"), 900))
        self.assertEqual(self.read()["agreed"], 900)


class AgreedAtTests(unittest.TestCase):
    def test_agreed(self): self.assertEqual(agreed_at({"agreed": 7, "changed": 3, "checked": 9}), 7)
    def test_old_file_falls_back_to_changed(self): self.assertEqual(agreed_at({"changed": 3, "checked": 9}), 3)
    def test_never(self): self.assertIsNone(agreed_at({"checked": 9}))
    def test_junk(self): self.assertIsNone(agreed_at({"agreed": "x"}))
    def test_not_a_dict(self): self.assertIsNone(agreed_at([1, 2]))


class FetchTests(unittest.TestCase):
    """The two sites, and that the address is always asked over IPv4 with full certificate checks (no network)."""

    def test_sites_ipv4_only_and_independent(self):
        self.assertEqual(SITES, ["https://api.ipify.org", "https://checkip.amazonaws.com"])

    def test_fetch_resolves_ipv4_only(self):
        asked = []

        def fake_getaddrinfo(host, port, family=0, type=0, *a, **k):
            asked.append((host, port, family))
            raise OSError("no network in tests")

        real = address.socket.getaddrinfo
        address.socket.getaddrinfo = fake_getaddrinfo
        try:
            self.assertIsNone(address._http_fetch("https://checkip.amazonaws.com"))
        finally:
            address.socket.getaddrinfo = real
        self.assertEqual(asked, [("checkip.amazonaws.com", 443, socket.AF_INET)])

    def test_fetch_connects_to_the_ipv4_answer_and_checks_the_certificate_for_the_name(self):
        seen = {}

        class FakeSock:
            def close(self): pass

        def fake_getaddrinfo(host, port, family=0, type=0, *a, **k):
            return [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("192.0.2.7", port))]

        def fake_create_connection(addr, timeout=None, *a, **k):
            seen["addr"] = addr
            return FakeSock()

        def fake_wrap(ctx_self, sock, server_hostname=None, **k):
            seen["sni"] = server_hostname
            seen["check_hostname"] = ctx_self.check_hostname
            seen["verify"] = ctx_self.verify_mode
            raise ssl.SSLError("stop here")

        saved = (address.socket.getaddrinfo, address.socket.create_connection, ssl.SSLContext.wrap_socket)
        address.socket.getaddrinfo = fake_getaddrinfo
        address.socket.create_connection = fake_create_connection
        ssl.SSLContext.wrap_socket = fake_wrap
        try:
            self.assertIsNone(address._http_fetch("https://api.ipify.org"))
        finally:
            address.socket.getaddrinfo, address.socket.create_connection, ssl.SSLContext.wrap_socket = saved
        self.assertEqual(seen["addr"], ("192.0.2.7", 443))
        self.assertEqual(seen["sni"], "api.ipify.org")
        self.assertTrue(seen["check_hostname"])
        self.assertEqual(seen["verify"], ssl.CERT_REQUIRED)

    def test_only_https(self):
        self.assertIsNone(address._http_fetch("http://api.ipify.org"))


if __name__ == "__main__":
    unittest.main()
