# SPDX-License-Identifier: GPL-3.0-or-later
"""The address desk: a tiny HTTP service on the tunnel address only.

Answers exactly two requests: GET /address and POST /forget.
The caller's identity comes only from the socket, never from the request.
"""
from __future__ import annotations

import ipaddress
import json
import os
import socket
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_HEADER_BYTES = 1024
MAX_REQUEST_BYTES = 2048   # hard cap on bytes read from one connection
MAX_CONNECTIONS = 16       # simultaneous connections; extra ones are closed at once
DEADLINE = 10.0            # seconds one connection may live in total
PHONES = ("10.8.0.2", "10.8.0.254")   # the only senders answered: phones' tunnel addresses (10.8.0.1 is this computer)


def in_range(addr: str, allowed) -> bool:
    """True only for an IPv4 [addr] from allowed[0] to allowed[1] (inclusive)."""
    try:
        ip = ipaddress.IPv4Address(addr)
        return ipaddress.IPv4Address(allowed[0]) <= ip <= ipaddress.IPv4Address(allowed[1])
    except (ValueError, TypeError, IndexError):
        return False


class LimitedReader:
    """Wraps rfile: serves at most `limit` bytes, then reports `exceeded`."""

    def __init__(self, raw, limit: int):
        self.raw = raw
        self.left = limit
        self.exceeded = False

    def readline(self, size: int = -1) -> bytes:
        if self.left <= 0:
            self.exceeded = True
            return b""
        n = self.left if size is None or size < 0 else min(size, self.left)
        data = self.raw.readline(n)
        self.left -= len(data)
        if self.left <= 0 and not data.endswith(b"\n"):
            self.exceeded = True
        return data

    def read(self, size: int = -1) -> bytes:
        # Nobody should read a body; refuse.
        self.exceeded = True
        return b""

    def close(self) -> None:
        self.raw.close()

    def __getattr__(self, name):
        return getattr(self.raw, name)


def read_address(state_path: str):
    try:
        with open(state_path) as f:
            addr = json.load(f).get("address")
    except (OSError, ValueError, AttributeError):
        return None
    return addr if isinstance(addr, str) and addr else None


def touch(directory: str, name: str) -> None:
    with open(os.path.join(directory, name), "a"):
        pass
    os.utime(os.path.join(directory, name))


class Handler(BaseHTTPRequestHandler):
    timeout = 5
    server_version = "mojocam-desk"
    sys_version = ""

    def log_message(self, *args):
        pass

    expired = False
    timer = None

    def setup(self) -> None:
        super().setup()
        self.rfile = LimitedReader(self.rfile, MAX_REQUEST_BYTES)
        self.timer = threading.Timer(self.server.deadline, self._expire)
        self.timer.daemon = True
        self.timer.start()

    def _expire(self) -> None:
        self.expired = True
        try:
            self.connection.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass

    def finish(self) -> None:
        if self.timer is not None:
            self.timer.cancel()
        super().finish()

    def parse_request(self) -> bool:
        ok = super().parse_request()
        if self.rfile.exceeded or self.expired:
            self.close_connection = True
            if ok:
                self.send_error(400, "Request too large or too slow")
            return False
        if not ok:
            return False
        total = sum(len(k) + len(v) + 4 for k, v in self.headers.items())
        if total > MAX_HEADER_BYTES:
            self.close_connection = True
            self.send_error(400, "Headers too large")
            return False
        return True

    def reply(self, code: int, body: bytes = b"") -> None:
        self.send_response(code)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        if body:
            self.wfile.write(body)

    def caller(self):
        """The sender's tunnel address, or None (refused, nothing touched) for anyone else - e.g. a home-Wi-Fi
        device that routed itself to the tunnel subnet through this computer."""
        addr = self.client_address[0]
        if not in_range(addr, self.server.allowed):
            return None
        return str(ipaddress.IPv4Address(addr))

    def do_GET(self):
        if self.path != "/address":
            return self.reply(404)
        who = self.caller()
        if who is None:
            return self.reply(400)
        addr = read_address(self.server.state_path)
        if addr is None:
            return self.reply(503)
        try:
            touch(self.server.fetched_dir, who)
        except OSError:
            pass
        self.reply(200, addr.encode())

    def do_POST(self):
        if self.path != "/forget":
            return self.reply(404)
        if "Transfer-Encoding" in self.headers or self.headers.get("Content-Length", "0").strip() != "0":
            return self.reply(400)
        who = self.caller()
        if who is None:
            return self.reply(400)
        try:
            touch(self.server.queue_dir, who)
        except OSError:
            return self.reply(500)
        self.reply(202)

    def _refuse(self):
        self.reply(405)

    do_PUT = do_DELETE = do_PATCH = do_HEAD = do_OPTIONS = _refuse


class Desk(ThreadingHTTPServer):
    daemon_threads = True
    deadline = DEADLINE
    allowed = PHONES
    slots = threading.BoundedSemaphore(MAX_CONNECTIONS)

    def handle_error(self, request, client_address):
        pass  # a client that vanishes mid-reply is normal; log nothing

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        super().process_request(request, client_address)

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.slots.release()


def make_server(bind, state_path: str, queue_dir: str, fetched_dir: str,
                max_connections: int = MAX_CONNECTIONS,
                deadline: float = DEADLINE, allowed=PHONES) -> ThreadingHTTPServer:
    server = Desk(bind, Handler)
    server.allowed = (str(ipaddress.IPv4Address(allowed[0])), str(ipaddress.IPv4Address(allowed[1])))
    server.slots = threading.BoundedSemaphore(max_connections)
    server.deadline = deadline
    server.state_path = state_path
    server.queue_dir = queue_dir
    server.fetched_dir = fetched_dir
    return server


def main() -> None:
    server = make_server(("10.8.0.1", 8766), "/var/lib/mojocam-box/address.json",
                         "/run/mojocam-box/forget", "/var/lib/mojocam-box/fetched")
    server.serve_forever()


if __name__ == "__main__":
    main()
