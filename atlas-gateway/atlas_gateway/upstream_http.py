"""Bounded outbound HTTP helpers for Atlas Gateway application services."""
from __future__ import annotations

from typing import Callable
from urllib.request import Request, urlopen
import json


class UpstreamHttpClient:
    """Shared bounded HTTP/JSON client for ordinary Gateway upstream calls.

    Security-sensitive proxy/subtitle workloads intentionally keep their dedicated
    redirect-aware services. This client preserves the Gateway's legacy ordinary
    urlopen behavior while centralizing concurrency, headers and response bounds.
    """

    def __init__(
        self,
        *,
        user_agent: str,
        network_slots,
        urlopen_fn: Callable = urlopen,
    ) -> None:
        self._user_agent = user_agent
        self._network_slots = network_slots
        self._urlopen = urlopen_fn

    def read_limited(
        self,
        url: str,
        max_bytes: int,
        accept: str,
        timeout: float = 8.0,
    ) -> tuple[bytes, str]:
        request = Request(url, headers={"User-Agent": self._user_agent, "Accept": accept})
        with self._network_slots:
            with self._urlopen(request, timeout=timeout) as response:
                length = response.headers.get("Content-Length")
                if length and int(length) > max_bytes:
                    raise ValueError("upstream response too large")
                data = response.read(max_bytes + 1)
                if len(data) > max_bytes:
                    raise ValueError("upstream response too large")
                return data, response.headers.get_content_type()

    def read_json(self, url: str, max_bytes: int) -> dict:
        raw, _ = self.read_limited(url, max_bytes, "application/json")
        value = json.loads(raw)
        return value if isinstance(value, dict) else {}
