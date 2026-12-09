#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Learn the home's public IPv4 address by asking two independent sites.

The address is accepted only when both sites give the same public address. Both are asked over IPv4 only
(on a home with IPv6 too, an IPv6 answer would never match) and are run by different operators.

address.json: "address", "changed" (when it last changed), "checked" (last attempt, agreed or not) and "agreed"
(last time both sites agreed - the address may be unchanged). Older files have no "agreed".
"""
from __future__ import annotations

import http.client
import ipaddress
import json
import os
import socket
import ssl
import sys
import urllib.parse
from typing import Callable, List, Optional

SITES = ["https://api.ipify.org", "https://checkip.amazonaws.com"]   # IPv4-only answers, independent operators
STATE_PATH = "/var/lib/mojocam-box/address.json"
_CGNAT = ipaddress.IPv4Network("100.64.0.0/10")


def is_public_ipv4(s: str) -> bool:
    try:
        ip = ipaddress.IPv4Address(s)
    except (ValueError, TypeError):
        return False
    if ip in _CGNAT:
        return False
    return ip.is_global


def agreed_address(answers: List[Optional[str]]) -> Optional[str]:
    if len(answers) != 2 or any(a is None for a in answers):
        return None
    a, b = (x.strip() for x in answers)
    if a == b and is_public_ipv4(a):
        return a
    return None


def _read(state_path: str) -> dict:
    try:
        with open(state_path) as f:
            data = json.load(f)
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _write_atomic(state_path: str, data: dict) -> None:
    tmp = state_path + ".tmp"
    with open(tmp, "w") as f:
        json.dump(data, f)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, state_path)


def update(state_path: str, fetch: Callable[[str], Optional[str]], now: float) -> bool:
    answers: List[Optional[str]] = []
    for site in SITES:
        try:
            answers.append(fetch(site))
        except Exception:
            answers.append(None)
    addr = agreed_address(answers)
    old = _read(state_path)
    if addr is None:
        if old.get("address"):
            old["checked"] = now
            _write_atomic(state_path, old)
        return False
    changed = old.get("address") != addr
    _write_atomic(state_path, {
        "address": addr,
        "changed": now if changed else old.get("changed", now),
        "checked": now,
        "agreed": now,
    })
    return changed


def agreed_at(data) -> Optional[float]:
    """When both sites last agreed. Older files have no "agreed": their last change is the last sure agreement."""
    if not isinstance(data, dict):
        return None
    for key in ("agreed", "changed"):
        v = data.get(key)
        if isinstance(v, (int, float)) and not isinstance(v, bool):
            return float(v)
    return None


class _IPv4HTTPSConnection(http.client.HTTPSConnection):
    """HTTPS that connects over IPv4 only. The certificate is still checked against the site's name."""

    def __init__(self, host: str, context: ssl.SSLContext, timeout: float) -> None:
        super().__init__(host, 443, timeout=timeout, context=context)
        self._ipv4_context = context

    def connect(self) -> None:
        infos = socket.getaddrinfo(self.host, self.port, socket.AF_INET, socket.SOCK_STREAM)
        if not infos:
            raise OSError("no IPv4 address for " + self.host)
        last: Optional[Exception] = None
        for _family, _type, _proto, _name, sockaddr in infos:
            try:
                sock = socket.create_connection((sockaddr[0], self.port), self.timeout)
            except OSError as e:
                last = e
                continue
            try:
                self.sock = self._ipv4_context.wrap_socket(sock, server_hostname=self.host)
            except Exception:
                sock.close()
                raise
            return
        raise last if last else OSError("no connection to " + self.host)


def _http_fetch(url: str) -> Optional[str]:
    try:
        u = urllib.parse.urlsplit(url)
        if u.scheme != "https" or not u.hostname:
            return None
        context = ssl.create_default_context()   # certificate and host name checks on
        conn = _IPv4HTTPSConnection(u.hostname, context, 10)
        try:
            conn.request("GET", u.path or "/", headers={"User-Agent": "mojocam-box", "Connection": "close"})
            r = conn.getresponse()
            if r.status != 200:
                return None
            return r.read(100).decode("ascii", "replace")
        finally:
            conn.close()
    except Exception:
        return None


def main() -> int:
    import time
    changed = update(STATE_PATH, _http_fetch, time.time())
    print("address changed" if changed else "address unchanged")
    return 0


if __name__ == "__main__":
    sys.exit(main())
