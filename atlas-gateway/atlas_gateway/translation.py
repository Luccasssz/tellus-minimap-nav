"""Translation and subtitle network orchestration for the Atlas Gateway."""
from __future__ import annotations

from collections import OrderedDict
from collections.abc import Callable, Iterable
from typing import Any
from urllib.error import HTTPError
from urllib.parse import urljoin
from urllib.request import Request, urlopen
import hashlib
import json
import os
import threading
import time

SubtitleDocumentTranslator = Callable[[str, str, str], str]
TargetValidator = Callable[[str, Iterable[str]], str]


class TranslationService:
    """Own translation HTTP and translated-subtitle fetch/cache orchestration.

    Subtitle document parsing/timing preservation deliberately remains in ``subtitles.py`` and is
    injected for each translated document. This service owns only the network/config/cache layer.
    """

    def __init__(
        self,
        *,
        endpoint: str,
        api_key: str,
        user_agent: str,
        max_json_bytes: int,
        max_subtitle_bytes: int,
        response_cache: OrderedDict[str, tuple[float, object]],
        lock: threading.RLock,
        max_response_cache: int,
        network_slots: Any,
        no_redirect_opener: Any,
        validate_target: TargetValidator,
        media_host_patterns: Iterable[str],
        urlopen_fn: Callable[..., Any] = urlopen,
        clock: Callable[[], float] = time.time,
    ) -> None:
        self._endpoint = endpoint.strip()
        self._api_key = api_key.strip()
        self._user_agent = user_agent
        self._max_json_bytes = max_json_bytes
        self._max_subtitle_bytes = max_subtitle_bytes
        self._response_cache = response_cache
        self._lock = lock
        self._max_response_cache = max_response_cache
        self._network_slots = network_slots
        self._no_redirect_opener = no_redirect_opener
        self._validate_target = validate_target
        self._media_host_patterns = tuple(media_host_patterns)
        self._urlopen = urlopen_fn
        self._clock = clock

    @classmethod
    def from_environment(cls, **kwargs: Any) -> "TranslationService":
        return cls(
            endpoint=os.environ.get("ATLAS_TRANSLATE_ENDPOINT", ""),
            api_key=os.environ.get("ATLAS_TRANSLATE_API_KEY", ""),
            **kwargs,
        )

    @property
    def configured(self) -> bool:
        return bool(self._endpoint)

    def translate_text(self, text: str, source: str, target: str) -> str | None:
        if not self._endpoint or not text.strip() or not target:
            return None
        payload: dict[str, str] = {
            "q": text,
            "source": source or "auto",
            "target": target.replace("_", "-").split("-", 1)[0],
            "format": "text",
        }
        if self._api_key:
            payload["api_key"] = self._api_key
        raw = json.dumps(payload).encode("utf-8")
        request = Request(
            self._endpoint,
            data=raw,
            headers={"User-Agent": self._user_agent, "Content-Type": "application/json", "Accept": "application/json"},
            method="POST",
        )
        try:
            with self._network_slots:
                with self._urlopen(request, timeout=12) as response:
                    data = response.read(self._max_json_bytes + 1)
            if len(data) > self._max_json_bytes:
                return None
            obj = json.loads(data)
            value = obj.get("translatedText") if isinstance(obj, dict) else None
            return str(value).strip() if value else None
        except Exception:
            return None

    def fetch_subtitle_text(self, url: str) -> tuple[str, str]:
        """Fetch an allowlisted subtitle file; every redirect target is revalidated."""
        current = self._validate_target(url, self._media_host_patterns)
        for _ in range(4):
            request = Request(
                current,
                headers={
                    "User-Agent": self._user_agent,
                    "Accept": "text/vtt,text/plain,application/x-subrip;q=0.9,*/*;q=0.1",
                },
            )
            try:
                with self._network_slots:
                    response = self._no_redirect_opener.open(request, timeout=10)
            except HTTPError as error:
                if error.code in {301, 302, 303, 307, 308}:
                    location = error.headers.get("Location")
                    if not location:
                        raise ValueError("redirect without location")
                    current = self._validate_target(urljoin(current, location), self._media_host_patterns)
                    continue
                raise
            with response:
                status = getattr(response, "status", 200)
                if status in {301, 302, 303, 307, 308}:
                    location = response.headers.get("Location")
                    if not location:
                        raise ValueError("redirect without location")
                    current = self._validate_target(urljoin(current, location), self._media_host_patterns)
                    continue
                if status != 200:
                    raise ValueError(f"subtitle upstream HTTP {status}")
                length = response.headers.get("Content-Length")
                if length and int(length) > self._max_subtitle_bytes:
                    raise ValueError("subtitle response too large")
                raw = response.read(self._max_subtitle_bytes + 1)
                if len(raw) > self._max_subtitle_bytes or not raw:
                    raise ValueError("subtitle response too large or empty")
                charset = response.headers.get_content_charset() or "utf-8"
                return raw.decode(charset, errors="replace"), current
        raise ValueError("too many redirects")

    def translated_subtitle(
        self,
        url: str,
        source: str,
        target: str,
        translate_document: SubtitleDocumentTranslator,
    ) -> str:
        source_base = (source or "auto").replace("_", "-").split("-", 1)[0].lower()
        target_base = (target or "").replace("_", "-").split("-", 1)[0].lower()
        if not target_base:
            raise ValueError("missing target language")
        key = "subtitle:" + hashlib.sha256(f"{url}|{source_base}|{target_base}".encode("utf-8")).hexdigest()
        now = self._clock()
        with self._lock:
            cached = self._response_cache.get(key)
            if cached and now - cached[0] < 24 * 60 * 60 and isinstance(cached[1], str):
                self._response_cache.move_to_end(key)
                return cached[1]
            if cached:
                self._response_cache.pop(key, None)

        original, _ = self.fetch_subtitle_text(url)
        if source_base and source_base != "auto" and source_base == target_base:
            output = original if original.lstrip().startswith("WEBVTT") else translate_document(original, source_base, target_base)
        else:
            if not self.configured:
                raise RuntimeError("translation service is not configured")
            output = translate_document(original, source_base, target_base)

        with self._lock:
            self._response_cache[key] = (now, output)
            self._response_cache.move_to_end(key)
            while len(self._response_cache) > self._max_response_cache:
                self._response_cache.popitem(last=False)
        return output
