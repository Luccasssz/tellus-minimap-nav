"""Security boundary for Atlas Gateway authentication, SSRF validation and rate limits."""
from __future__ import annotations

from collections import OrderedDict
from collections.abc import Callable, Iterable
from http.server import BaseHTTPRequestHandler
from urllib.parse import urlparse
from urllib.request import HTTPRedirectHandler
import hmac
import ipaddress
import math
import socket
import threading
import time


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def host_pattern_matches(host: str, pattern: str) -> bool:
    host, pattern = host.lower().rstrip("."), pattern.lower().rstrip(".")
    if pattern.startswith("*."):
        suffix = pattern[2:]
        return host == suffix or host.endswith("." + suffix)
    return host == pattern


def validate_media_target(
    url: str,
    media_host_patterns: Iterable[str],
    resolver: Callable[..., list] = socket.getaddrinfo,
) -> str:
    parsed = urlparse(url)
    if parsed.scheme.lower() not in {"http", "https"} or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("unsupported media target")
    if parsed.port not in (None, 80, 443):
        raise ValueError("unsupported media port")
    host = parsed.hostname.lower().rstrip(".")
    if not any(host_pattern_matches(host, pattern) for pattern in media_host_patterns):
        raise ValueError("media host is not allowlisted")
    port = parsed.port or (443 if parsed.scheme.lower() == "https" else 80)
    infos = resolver(host, port, type=socket.SOCK_STREAM)
    if not infos:
        raise ValueError("media host did not resolve")
    for info in infos:
        address = ipaddress.ip_address(info[4][0])
        if not address.is_global:
            raise ValueError("media host resolved to a non-public address")
    return url


def request_client_key(handler: BaseHTTPRequestHandler, trust_reverse_proxy: bool) -> str:
    if trust_reverse_proxy:
        forwarded = handler.headers.get("X-Forwarded-For", "").split(",", 1)[0].strip()
        if forwarded:
            try:
                return str(ipaddress.ip_address(forwarded))
            except ValueError:
                pass
    return str(handler.client_address[0])


def bearer_authorized(handler: BaseHTTPRequestHandler, auth_token: str) -> bool:
    if not auth_token:
        return True
    value = handler.headers.get("Authorization", "").strip()
    if not value.lower().startswith("bearer "):
        return False
    supplied = value[7:].strip()
    return bool(supplied) and hmac.compare_digest(supplied, auth_token)


class TokenBucketRateLimiter:
    def __init__(
        self,
        per_minute: int,
        burst: int,
        *,
        max_clients: int = 4096,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._per_minute = per_minute
        self._burst = burst
        self._max_clients = max_clients
        self._clock = clock
        self._lock = threading.Lock()
        self._buckets: OrderedDict[str, tuple[float, float]] = OrderedDict()

    def allow(self, client_key: str) -> tuple[bool, int]:
        if self._per_minute <= 0:
            return True, 0
        now = self._clock()
        refill_per_second = self._per_minute / 60.0
        with self._lock:
            tokens, updated = self._buckets.get(client_key, (float(self._burst), now))
            tokens = min(float(self._burst), tokens + max(0.0, now - updated) * refill_per_second)
            allowed = tokens >= 1.0
            if allowed:
                tokens -= 1.0
            self._buckets[client_key] = (tokens, now)
            self._buckets.move_to_end(client_key)
            while len(self._buckets) > self._max_clients:
                self._buckets.popitem(last=False)
            if allowed:
                return True, 0
            retry = max(1, math.ceil((1.0 - tokens) / refill_per_second)) if refill_per_second > 0 else 60
            return False, retry
