#!/usr/bin/env python3
"""Conservative whitelist web extractor for Tellus Atlas Gateway.

This module is intentionally *not* a general-purpose crawler. An operator must register each
source in ``data/connectors/sources.json`` and each knowledge entity must explicitly reference a
registered source. Full text is fetched only when the connector declares ``display_mode`` as
``full_text``. The extractor checks robots.txt, validates DNS/IPs on every redirect, caps response
size, and keeps a small TTL cache.

For MediaWiki/Wikipedia, use their APIs in ``server.py`` instead. This extractor exists for
operators who have permission to display content from another structured/public knowledge site.
"""
from __future__ import annotations

from collections import OrderedDict
from html.parser import HTMLParser
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urljoin, urlparse
from urllib.request import HTTPRedirectHandler, Request, build_opener
from urllib import robotparser
import ipaddress
import json
import re
import socket
import threading
import time

USER_AGENT = "TellusAtlasGateway/0.0.1 (+knowledge connector)"
MAX_HTML_BYTES = 2 * 1024 * 1024
MAX_EXTRACT_CHARS = 24000
MAX_CACHE = 128
CACHE_TTL = 30 * 60

_lock = threading.RLock()
_registry_mtime = -1.0
_registry: dict[str, dict] = {}
_cache: OrderedDict[str, tuple[float, list[dict]]] = OrderedDict()


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


_opener = build_opener(_NoRedirect)


class _ArticleParser(HTMLParser):
    """Extract readable headings/paragraphs from article/main/body without executing anything."""

    _block_tags = {"p", "li", "blockquote", "pre"}
    _heading_tags = {"h1", "h2", "h3", "h4"}
    _ignore_tags = {"script", "style", "noscript", "svg", "canvas", "nav", "footer", "form", "aside"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.depth = 0
        self.article_depth: int | None = None
        self.main_depth: int | None = None
        self.ignore_depth = 0
        self.capture_tag: str | None = None
        self.capture: list[str] = []
        self.items: list[tuple[str, str]] = []

    def _in_content(self) -> bool:
        # Prefer semantic article/main if present; before they are discovered, body text is allowed.
        if self.article_depth is not None:
            return self.depth >= self.article_depth
        if self.main_depth is not None:
            return self.depth >= self.main_depth
        return True

    def handle_starttag(self, tag, attrs):
        tag = tag.lower()
        self.depth += 1
        if tag in self._ignore_tags:
            self.ignore_depth += 1
        if tag == "article" and self.article_depth is None:
            self.article_depth = self.depth
        if tag == "main" and self.main_depth is None:
            self.main_depth = self.depth
        if self.ignore_depth == 0 and self._in_content() and (tag in self._block_tags or tag in self._heading_tags):
            self.capture_tag = tag
            self.capture = []

    def handle_endtag(self, tag):
        tag = tag.lower()
        if self.capture_tag == tag:
            text = re.sub(r"\s+", " ", " ".join(self.capture)).strip()
            if text:
                kind = "heading" if tag in self._heading_tags else "text"
                self.items.append((kind, text))
            self.capture_tag = None
            self.capture = []
        if tag in self._ignore_tags and self.ignore_depth:
            self.ignore_depth -= 1
        if self.article_depth == self.depth and tag == "article":
            self.article_depth = None
        if self.main_depth == self.depth and tag == "main":
            self.main_depth = None
        self.depth = max(0, self.depth - 1)

    def handle_data(self, data):
        if self.ignore_depth == 0 and self.capture_tag and self._in_content():
            value = data.strip()
            if value:
                self.capture.append(value)


def _load_registry(path: Path) -> dict[str, dict]:
    global _registry_mtime, _registry
    try:
        stat = path.stat()
    except OSError:
        return {}
    with _lock:
        if stat.st_mtime == _registry_mtime:
            return _registry
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            values = raw.get("connectors", raw) if isinstance(raw, dict) else raw
            registry: dict[str, dict] = {}
            if isinstance(values, list):
                for item in values:
                    if not isinstance(item, dict):
                        continue
                    connector_id = str(item.get("id", "")).strip()
                    hosts = [str(x).strip().lower().rstrip(".") for x in item.get("allowed_hosts", []) if str(x).strip()]
                    if not connector_id or not hosts:
                        continue
                    mode = str(item.get("display_mode", "link_only")).strip().lower()
                    if mode not in {"full_text", "summary_only", "link_only"}:
                        mode = "link_only"
                    registry[connector_id] = {**item, "allowed_hosts": hosts, "display_mode": mode}
            _registry, _registry_mtime = registry, stat.st_mtime
            return registry
        except Exception:
            _registry, _registry_mtime = {}, stat.st_mtime
            return {}


def _host_allowed(host: str, allowed_hosts: list[str]) -> bool:
    host = host.lower().rstrip(".")
    for pattern in allowed_hosts:
        if pattern.startswith("*."):
            suffix = pattern[2:]
            if host == suffix or host.endswith("." + suffix):
                return True
        elif host == pattern:
            return True
    return False


def _validate_url(url: str, connector: dict) -> str:
    parsed = urlparse(url)
    if parsed.scheme.lower() not in {"http", "https"} or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("unsupported connector URL")
    if parsed.port not in (None, 80, 443):
        raise ValueError("unsupported connector port")
    host = parsed.hostname.lower().rstrip(".")
    if not _host_allowed(host, connector.get("allowed_hosts", [])):
        raise ValueError("connector host is not allowlisted")
    prefixes = [str(x) for x in connector.get("path_prefixes", []) if str(x)]
    if prefixes and not any(parsed.path.startswith(prefix) for prefix in prefixes):
        raise ValueError("connector path is outside allowlist")
    infos = socket.getaddrinfo(host, parsed.port or (443 if parsed.scheme.lower() == "https" else 80), type=socket.SOCK_STREAM)
    if not infos:
        raise ValueError("connector host did not resolve")
    for info in infos:
        if not ipaddress.ip_address(info[4][0]).is_global:
            raise ValueError("connector resolved to non-public address")
    return url


def _robots_allowed(url: str, connector: dict) -> bool:
    if connector.get("respect_robots", True) is False:
        # Explicit opt-out exists only for operators controlling the target themselves.
        return True
    parsed = urlparse(url)
    robots_url = f"{parsed.scheme}://{parsed.netloc}/robots.txt"
    rp = robotparser.RobotFileParser()
    rp.set_url(robots_url)
    try:
        rp.read()
        return rp.can_fetch(USER_AGENT, url)
    except Exception:
        # Failure to inspect robots is fail-closed for third-party extraction.
        return False


def _fetch_html(url: str, connector: dict, timeout: float = 10.0) -> str:
    current = _validate_url(url, connector)
    for _ in range(4):
        request = Request(current, headers={"User-Agent": USER_AGENT, "Accept": "text/html,application/xhtml+xml;q=0.9"})
        try:
            response = _opener.open(request, timeout=timeout)
        except HTTPError as error:
            if error.code in {301, 302, 303, 307, 308}:
                location = error.headers.get("Location")
                if not location:
                    raise ValueError("redirect without location")
                current = _validate_url(urljoin(current, location), connector)
                continue
            raise
        with response:
            status = getattr(response, "status", 200)
            if status in {301, 302, 303, 307, 308}:
                location = response.headers.get("Location")
                if not location:
                    raise ValueError("redirect without location")
                current = _validate_url(urljoin(current, location), connector)
                continue
            if status != 200:
                raise ValueError(f"connector HTTP {status}")
            content_type = response.headers.get_content_type().lower()
            if content_type not in {"text/html", "application/xhtml+xml"}:
                raise ValueError("connector response is not HTML")
            length = response.headers.get("Content-Length")
            if length and int(length) > MAX_HTML_BYTES:
                raise ValueError("connector response too large")
            raw = response.read(MAX_HTML_BYTES + 1)
            if len(raw) > MAX_HTML_BYTES:
                raise ValueError("connector response too large")
            charset = response.headers.get_content_charset() or "utf-8"
            return raw.decode(charset, errors="replace")
    raise ValueError("too many redirects")


def _to_sections(html_text: str, source: dict, connector: dict) -> list[dict]:
    parser = _ArticleParser()
    parser.feed(html_text)
    source_name = str(source.get("source_name") or connector.get("name") or connector.get("id") or "Web source")
    source_url = str(source.get("url", ""))
    source_language = str(source.get("source_language") or connector.get("language") or "")
    license_name = str(source.get("license") or connector.get("license") or "")
    mode = connector.get("display_mode", "link_only")
    max_chars = min(MAX_EXTRACT_CHARS, max(500, int(connector.get("max_chars", MAX_EXTRACT_CHARS))))
    if mode == "link_only":
        return []

    sections: list[dict] = []
    current_title = str(source.get("title", "")).strip()
    current_parts: list[str] = []
    total = 0

    def flush():
        nonlocal current_title, current_parts, total
        text = "\n\n".join(current_parts).strip()
        if not text:
            current_parts = []
            return
        remaining = max_chars - total
        if remaining <= 0:
            current_parts = []
            return
        text = text[:remaining]
        if mode == "summary_only":
            text = text[: min(len(text), 1800)]
        total += len(text)
        sections.append({
            "title": current_title,
            "text": text,
            "source_name": source_name,
            "source_url": source_url,
            "source_language": source_language,
            "translated": False,
            "license": license_name,
            "connector_id": str(connector.get("id", "")),
        })
        current_parts = []

    for kind, text in parser.items:
        if total >= max_chars:
            break
        if kind == "heading":
            if current_parts:
                flush()
            current_title = text[:180]
        else:
            if len(text) >= 35:  # reject navigation fragments/button labels
                current_parts.append(text)
                if mode == "summary_only" and sum(len(x) for x in current_parts) >= 1800:
                    break
    flush()
    return sections[:12]


def extract_entity_sources(entity: dict, registry_path: Path) -> list[dict]:
    """Fetch sections from explicitly registered sources attached to one entity."""
    sources = entity.get("web_sources") if isinstance(entity, dict) else None
    if not isinstance(sources, list) or not sources:
        return []
    registry = _load_registry(registry_path)
    out: list[dict] = []
    for source in sources[:6]:
        if not isinstance(source, dict):
            continue
        connector_id = str(source.get("connector", "")).strip()
        connector = registry.get(connector_id)
        url = str(source.get("url", "")).strip()
        if not connector or not url or connector.get("display_mode") == "link_only":
            continue
        cache_key = connector_id + "|" + url
        now = time.time()
        with _lock:
            cached = _cache.get(cache_key)
            if cached and now - cached[0] < CACHE_TTL:
                _cache.move_to_end(cache_key)
                out.extend(dict(x) for x in cached[1])
                continue
            if cached:
                _cache.pop(cache_key, None)
        try:
            _validate_url(url, connector)
            if not _robots_allowed(url, connector):
                continue
            sections = _to_sections(_fetch_html(url, connector), source, connector)
        except Exception:
            sections = []
        with _lock:
            _cache[cache_key] = (now, [dict(x) for x in sections])
            _cache.move_to_end(cache_key)
            while len(_cache) > MAX_CACHE:
                _cache.popitem(last=False)
        out.extend(sections)
        if sum(len(str(s.get("text", ""))) for s in out) >= MAX_EXTRACT_CHARS:
            break
    return out[:12]
