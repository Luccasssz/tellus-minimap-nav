"""Bounded, SSRF-hardened network fetch boundary for Atlas Gateway media proxying."""
from __future__ import annotations

from collections.abc import Callable, Iterable
from urllib.error import HTTPError
from urllib.parse import urljoin
from urllib.request import Request


_REDIRECT_STATUSES = {301, 302, 303, 307, 308}


class MediaProxyService:
    """Owns validated media image fetching while leaving persistence to MediaDiskCache."""

    def __init__(
        self,
        *,
        user_agent: str,
        max_bytes: int,
        network_slots,
        no_redirect_opener,
        validate_target: Callable[[str, Iterable[str]], str],
        media_host_patterns: Iterable[str],
        max_redirects: int = 4,
        timeout_seconds: float = 10.0,
    ) -> None:
        self._user_agent = user_agent
        self._max_bytes = max_bytes
        self._network_slots = network_slots
        self._no_redirect_opener = no_redirect_opener
        self._validate_target = validate_target
        self._media_host_patterns = tuple(media_host_patterns)
        self._max_redirects = max_redirects
        self._timeout_seconds = timeout_seconds

    def fetch(self, url: str) -> tuple[bytes, str]:
        current = self._validate_target(url, self._media_host_patterns)
        for _ in range(self._max_redirects):
            request = Request(
                current,
                headers={
                    "User-Agent": self._user_agent,
                    "Accept": "image/png,image/jpeg,image/*;q=0.5",
                },
            )
            try:
                with self._network_slots:
                    response = self._no_redirect_opener.open(request, timeout=self._timeout_seconds)
            except HTTPError as error:
                if error.code in _REDIRECT_STATUSES:
                    current = self._redirect_target(current, error.headers.get("Location"))
                    continue
                raise

            with response:
                status = getattr(response, "status", 200)
                if status in _REDIRECT_STATUSES:
                    current = self._redirect_target(current, response.headers.get("Location"))
                    continue
                if status != 200:
                    raise ValueError(f"media upstream HTTP {status}")

                content_type = response.headers.get_content_type().lower()
                if not content_type.startswith("image/"):
                    raise ValueError("proxy target is not an image")

                length = response.headers.get("Content-Length")
                if length and int(length) > self._max_bytes:
                    raise ValueError("proxy image too large")

                data = response.read(self._max_bytes + 1)
                if len(data) > self._max_bytes or not data:
                    raise ValueError("proxy image too large or empty")
                return data, content_type

        raise ValueError("too many redirects")

    def _redirect_target(self, current: str, location: str | None) -> str:
        if not location:
            raise ValueError("redirect without location")
        return self._validate_target(urljoin(current, location), self._media_host_patterns)
