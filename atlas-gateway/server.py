#!/usr/bin/env python3
"""Tellus Atlas Gateway 0.0.1 reference server.

Stdlib-only gateway for the optional heavy/network-sensitive side of Tellus Minimap:
  * local knowledge and map tiles;
  * smart place search;
  * precise geographic/marine context;
  * scenery-photo and video metadata discovery;
  * lazy full-article sections;
  * SSRF-hardened image proxy/cache for networks that cannot reach some media CDNs;
  * optional upstream chaining and Wikimedia fallback.

The Minecraft client remains useful without this process. Operators can deploy regional gateways in
any country/network region; there is no China-vs-world protocol split.
"""
from __future__ import annotations

from collections import OrderedDict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, quote, unquote, urlencode, urlparse
from urllib.request import build_opener
import html
import json
import math
import mimetypes
import os
import re
import ssl
import sys
import threading
import time

_GATEWAY_MODULE_ROOT = Path(__file__).resolve().parent
if str(_GATEWAY_MODULE_ROOT) not in sys.path:
    sys.path.insert(0, str(_GATEWAY_MODULE_ROOT))

from atlas_gateway.geo import haversine
from atlas_gateway.knowledge import KnowledgeService, wiki_lang as _wiki_lang
from atlas_gateway.knowledge_content import KnowledgeContentService
from atlas_gateway.knowledge_index import KnowledgeIndex, entity_context as _entity_context, search_score as _search_score
from atlas_gateway.media import (
    absolute_media_urls as _absolute_media_urls,
    choose_video_derivative as _choose_video_derivative,
    commons_nearby_photos as _commons_nearby_photos,
    commons_nearby_videos as _commons_nearby_videos,
    local_media as _local_media,
    media_reject as _media_reject,
    merge_media as _merge_media,
)
from atlas_gateway.media_cache import MediaDiskCache
from atlas_gateway.media_proxy import MediaProxyService
from atlas_gateway.marine import MarineIndex
from atlas_gateway.runtime import GatewayRuntime
from atlas_gateway.subtitles import translate_subtitle_document as _translate_subtitle_document
from atlas_gateway.translation import TranslationService
from atlas_gateway.upstream_http import UpstreamHttpClient
from atlas_gateway.security import (
    NoRedirect,
    TokenBucketRateLimiter,
    bearer_authorized,
    request_client_key,
    validate_media_target,
)

try:
    from web_extract import extract_entity_sources
except Exception:
    extract_entity_sources = None

VERSION = "0.0.1"
ROOT = _GATEWAY_MODULE_ROOT
DATA_ROOT = Path(os.environ.get("ATLAS_DATA_ROOT", ROOT / "data")).resolve()
TILE_ROOT = Path(os.environ.get("ATLAS_TILE_ROOT", DATA_ROOT / "tiles")).resolve()
MEDIA_ROOT = Path(os.environ.get("ATLAS_MEDIA_ROOT", DATA_ROOT / "media")).resolve()
UPSTREAM = os.environ.get("ATLAS_UPSTREAM", "").rstrip("/")
PUBLIC_BASE = os.environ.get("ATLAS_PUBLIC_BASE", "").rstrip("/")
WIKIMEDIA_FALLBACK = os.environ.get("ATLAS_WIKIMEDIA_FALLBACK", "0").lower() in {"1", "true", "yes", "on"}
HOST = os.environ.get("ATLAS_HOST", "127.0.0.1")
PORT = int(os.environ.get("ATLAS_PORT", "8787"))
AUTH_TOKEN = os.environ.get("ATLAS_AUTH_TOKEN", "").strip()
TRUST_REVERSE_PROXY = os.environ.get("ATLAS_TRUST_REVERSE_PROXY", "0").lower() in {"1", "true", "yes", "on"}
TLS_CERT = os.environ.get("ATLAS_TLS_CERT", "").strip()
TLS_KEY = os.environ.get("ATLAS_TLS_KEY", "").strip()
try:
    RATE_LIMIT_PER_MINUTE = max(0, min(100000, int(os.environ.get("ATLAS_RATE_LIMIT_PER_MINUTE", "600"))))
except ValueError:
    RATE_LIMIT_PER_MINUTE = 600
try:
    RATE_LIMIT_BURST = max(1, min(10000, int(os.environ.get("ATLAS_RATE_LIMIT_BURST", "120"))))
except ValueError:
    RATE_LIMIT_BURST = 120
USER_AGENT = f"TellusAtlasGateway/{VERSION} (TellusMinimap geographic knowledge gateway)"
MAX_TILE_BYTES = 8 * 1024 * 1024
MAX_JSON_BYTES = 4 * 1024 * 1024
MAX_PROXY_BYTES = 8 * 1024 * 1024
MAX_SUBTITLE_BYTES = 768 * 1024
MAX_SUBTITLE_CUES = 240
CACHE_SECONDS = 300
MAX_RESPONSE_CACHE = 2048
try:
    NETWORK_CONCURRENCY = max(1, min(32, int(os.environ.get("ATLAS_NETWORK_CONCURRENCY", "8"))))
except ValueError:
    NETWORK_CONCURRENCY = 8

_DEFAULT_MEDIA_HOST_PATTERNS = (
    "wikimedia.org", "*.wikimedia.org", "wikipedia.org", "*.wikipedia.org",
    "bcebos.com", "*.bcebos.com", "bdimg.com", "*.bdimg.com",
    "hiphotos.baidu.com", "map.baidu.com",
    "autonavi.com", "*.autonavi.com", "amap.com", "*.amap.com",
)
_extra_proxy_hosts = tuple(x.strip().lower() for x in os.environ.get("ATLAS_MEDIA_PROXY_HOSTS", "").split(",") if x.strip())
MEDIA_HOST_PATTERNS = _DEFAULT_MEDIA_HOST_PATTERNS + _extra_proxy_hosts

def _build_runtime() -> GatewayRuntime:
    """Assemble process-wide Gateway subsystems and their shared concurrency state."""
    lock = threading.RLock()
    response_cache: OrderedDict[str, tuple[float, object]] = OrderedDict()
    network_slots = threading.BoundedSemaphore(NETWORK_CONCURRENCY)
    no_redirect_opener = build_opener(NoRedirect)
    upstream_http = UpstreamHttpClient(user_agent=USER_AGENT, network_slots=network_slots)
    knowledge_index = KnowledgeIndex.from_environment(DATA_ROOT, lock=lock, on_reload=response_cache.clear)
    translation = TranslationService.from_environment(
        user_agent=USER_AGENT,
        max_json_bytes=MAX_JSON_BYTES,
        max_subtitle_bytes=MAX_SUBTITLE_BYTES,
        response_cache=response_cache,
        lock=lock,
        max_response_cache=MAX_RESPONSE_CACHE,
        network_slots=network_slots,
        no_redirect_opener=no_redirect_opener,
        validate_target=validate_media_target,
        media_host_patterns=MEDIA_HOST_PATTERNS,
    )
    knowledge = KnowledgeService(
        knowledge_index,
        localized=localized,
        image_url=image_url,
        read_json=upstream_http.read_json,
        response_cache=response_cache,
        lock=lock,
        upstream=UPSTREAM,
        wikimedia_fallback=WIKIMEDIA_FALLBACK,
        cache_seconds=CACHE_SECONDS,
        max_response_cache=MAX_RESPONSE_CACHE,
    )
    knowledge_content = KnowledgeContentService.from_environment(
        DATA_ROOT,
        localized=localized,
        translate_text=translation.translate_text,
        read_json=upstream_http.read_json,
        wiki_lang=_wiki_lang,
        extract_entity_sources=extract_entity_sources,
    )
    return GatewayRuntime(
        lock=lock,
        response_cache=response_cache,
        network_slots=network_slots,
        no_redirect_opener=no_redirect_opener,
        tile_fetch_locks=tuple(threading.Lock() for _ in range(64)),
        media_fetch_locks=tuple(threading.Lock() for _ in range(64)),
        upstream_http=upstream_http,
        rate_limiter=TokenBucketRateLimiter(RATE_LIMIT_PER_MINUTE, RATE_LIMIT_BURST),
        knowledge_index=knowledge_index,
        knowledge=knowledge,
        knowledge_content=knowledge_content,
        marine=MarineIndex.from_environment(DATA_ROOT),
        translation=translation,
        media_cache=MediaDiskCache.from_environment(DATA_ROOT, MAX_PROXY_BYTES),
        media_proxy=MediaProxyService(
            user_agent=USER_AGENT,
            max_bytes=MAX_PROXY_BYTES,
            network_slots=network_slots,
            no_redirect_opener=no_redirect_opener,
            validate_target=validate_media_target,
            media_host_patterns=MEDIA_HOST_PATTERNS,
        ),
    )


_runtime: GatewayRuntime



def safe_child(root: Path, relative: str) -> Path | None:
    try:
        candidate = (root / relative).resolve()
        candidate.relative_to(root)
        return candidate
    except (ValueError, OSError):
        return None


def public_base(handler: BaseHTTPRequestHandler) -> str:
    if PUBLIC_BASE:
        return PUBLIC_BASE
    raw_host = handler.headers.get("Host", f"{HOST}:{PORT}").strip()
    host = raw_host if re.fullmatch(r"[A-Za-z0-9.\-\[\]:]+", raw_host) else f"{HOST}:{PORT}"
    forwarded = handler.headers.get("X-Forwarded-Proto", "").split(",", 1)[0].strip().lower() if TRUST_REVERSE_PROXY else ""
    scheme = forwarded if forwarded in {"http", "https"} else ("https" if TLS_CERT and TLS_KEY else "http")
    return f"{scheme}://{host}"


def read_limited(url: str, max_bytes: int, accept: str, timeout: float = 8.0) -> tuple[bytes, str]:
    """Compatibility facade over the shared ordinary-upstream HTTP client."""
    return _runtime.upstream_http.read_limited(url, max_bytes, accept, timeout)


def read_json(url: str, max_bytes: int = MAX_JSON_BYTES) -> dict:
    """Compatibility facade over the shared bounded JSON client."""
    return _runtime.upstream_http.read_json(url, max_bytes)


def localized(value, lang: str) -> str:
    if isinstance(value, (int, float)):
        return str(value)
    if isinstance(value, str):
        return value.strip()
    if not isinstance(value, dict):
        return ""
    language = (lang or "en").lower().replace("-", "_")
    base = language.split("_", 1)[0]
    for key in (language, base, "zh_cn" if base == "zh" else "", "en", "default"):
        candidate = value.get(key) if key else None
        if isinstance(candidate, str) and candidate.strip():
            return candidate.strip()
    for candidate in value.values():
        if isinstance(candidate, str) and candidate.strip():
            return candidate.strip()
    return ""


def load_entities() -> list[dict]:
    return _runtime.knowledge_index.load()


def candidate_entities(lat: float, lon: float) -> list[dict]:
    return _runtime.knowledge_index.candidates(lat, lon)


def nearest_entity(lat: float, lon: float) -> tuple[dict | None, float]:
    return _runtime.knowledge_index.nearest(lat, lon)


def image_url(value: str) -> str:
    value = str(value or "").strip()
    if value.startswith("media:"):
        return "/media/" + quote(value[6:].lstrip("/"), safe="/")
    return value


def wiki_lang(lang: str) -> str:
    return _wiki_lang(lang)


def strip_html(value: str) -> str:
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", value or ""))).strip()


_runtime = _build_runtime()



def normalize_local_entity(entity: dict, lang: str, distance: float) -> dict:
    return _runtime.knowledge.normalize_local_entity(entity, lang, distance)


def nearest_local(lat: float, lon: float, lang: str) -> dict | None:
    return _runtime.knowledge.nearest_local(lat, lon, lang)


def wikimedia_nearby(lat: float, lon: float, lang: str) -> dict | None:
    return _runtime.knowledge.wikimedia_nearby(lat, lon, lang)


def upstream_json(path: str, require_title: bool = False) -> dict | None:
    return _runtime.knowledge.upstream_json(path, require_title)


def cached_knowledge(lat: float, lon: float, lang: str) -> dict | None:
    return _runtime.knowledge.cached_nearby(lat, lon, lang)


def absolute_media_urls(value, base: str) -> list[str]:
    return _absolute_media_urls(value, base, image_url)


def local_media(lat: float, lon: float, lang: str, base: str, include_videos: bool) -> dict:
    return _local_media(
        lat, lon, lang, base, include_videos,
        nearest_entity=nearest_entity, localized=localized, image_url=image_url,
    )


def media_reject(text: str) -> bool:
    return _media_reject(text)


def commons_nearby_photos(lat: float, lon: float) -> list[dict]:
    return _commons_nearby_photos(lat, lon, read_json=read_json, strip_html=strip_html, haversine=haversine)


def choose_video_derivative(derivatives) -> str:
    return _choose_video_derivative(derivatives)


def commons_nearby_videos(lat: float, lon: float) -> list[dict]:
    return _commons_nearby_videos(lat, lon, read_json=read_json)


def merge_media(*sets: dict) -> dict:
    return _merge_media(*sets)

def search_score(query: str, name: str) -> int:
    return _search_score(query, name)


def entity_context(entity: dict, lang: str) -> str:
    return _entity_context(entity, lang, localized)


def search_local(query: str, lang: str, limit: int) -> list[dict]:
    return _runtime.knowledge_index.search(query, lang, limit, localized)


def load_marine_features() -> list[dict]:
    return _runtime.marine.load()


def marine_context(lat: float, lon: float, lang: str) -> dict | None:
    return _runtime.marine.context(lat, lon, lang, localized)


def local_geo_context(lat: float, lon: float, lang: str) -> dict | None:
    entity, _ = nearest_entity(lat, lon)
    if entity is not None:
        raw = entity.get("geo_context") if isinstance(entity.get("geo_context"), dict) else entity
        fields = {key: localized(raw.get(key, ""), lang) for key in ("continent", "country", "admin1", "admin2", "admin3", "town", "village", "neighbourhood", "ocean", "sea")}
        country_code = str(raw.get("country_code", raw.get("countryCode", ""))).strip().lower()[:2]
        water = bool(raw.get("water", False) or fields["ocean"] or fields["sea"])
        if any(fields.values()):
            return {"water": water, **fields, "country_code": country_code, "provider": str(raw.get("provider", entity.get("source_name", "Tellus Atlas")))}
    return marine_context(lat, lon, lang)


def translate_text(text: str, source: str, target: str) -> str | None:
    """Compatibility facade over TranslationService text translation ownership."""
    return _runtime.translation.translate_text(text, source, target)




def local_sections(entity: dict, lang: str) -> list[dict]:
    return _runtime.knowledge_content.local_sections(entity, lang)


def wikipedia_full(title: str, lang: str) -> list[dict]:
    return _runtime.knowledge_content.wikipedia_full(title, lang)




def fetch_media_proxy(url: str) -> tuple[bytes, str]:
    """Compatibility facade over MediaProxyService network fetch ownership."""
    return _runtime.media_proxy.fetch(url)


def fetch_subtitle_text(url: str) -> tuple[str, str]:
    """Compatibility facade over TranslationService subtitle fetch ownership."""
    return _runtime.translation.fetch_subtitle_text(url)


def translate_subtitle_document(text: str, source: str, target: str) -> str:
    """Compatibility facade over the extracted subtitle document transformation boundary."""
    return _translate_subtitle_document(
        text, source, target, translate_text, max_cues=MAX_SUBTITLE_CUES, batch_size=12
    )


def translated_subtitle(url: str, source: str, target: str) -> str:
    """Compatibility facade over TranslationService translated-subtitle orchestration."""
    return _runtime.translation.translated_subtitle(url, source, target, translate_subtitle_document)


def proxy_cache_path(url: str, content_type: str = "") -> Path:
    """Compatibility facade over MediaDiskCache path ownership."""
    return _runtime.media_cache.path_for(url, content_type)


def find_cached_proxy(url: str) -> tuple[Path, str] | None:
    """Compatibility facade over MediaDiskCache lookup/touch ownership."""
    return _runtime.media_cache.find(url)


def prune_media_cache() -> None:
    """Compatibility facade over MediaDiskCache bounded pruning."""
    _runtime.media_cache.prune()








class AtlasHTTPServer(ThreadingHTTPServer):
    request_queue_size = 128
    daemon_threads = True
    allow_reuse_address = True


class Handler(BaseHTTPRequestHandler):
    server_version = f"TellusAtlasGateway/{VERSION}"

    def log_message(self, fmt, *args):
        print(f"[{self.log_date_time_string()}] {self.address_string()} {fmt % args}")

    def send_json(self, value: object, status=200, cache="private, max-age=300"):
        body = json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers(); self.wfile.write(body)

    def send_bytes(self, body: bytes, content_type: str, cache: str):
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers(); self.wfile.write(body)

    def send_file(self, path: Path, cache: str, max_bytes=MAX_TILE_BYTES, content_type: str = ""):
        try:
            stat = path.stat()
            if not path.is_file() or stat.st_size > max_bytes:
                self.send_error(404); return
            content_type = content_type or mimetypes.guess_type(path.name)[0] or "application/octet-stream"
            self.send_response(200)
            self.send_header("Content-Type", content_type); self.send_header("Content-Length", str(stat.st_size))
            self.send_header("Cache-Control", cache); self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            with path.open("rb") as stream:
                while chunk := stream.read(64 * 1024): self.wfile.write(chunk)
        except OSError:
            self.send_error(404)

    def request_gate(self, path: str) -> bool:
        allowed, retry_after = _runtime.rate_limiter.allow(request_client_key(self, TRUST_REVERSE_PROXY))
        if not allowed:
            body = json.dumps({"error": "rate limit exceeded"}, separators=(",", ":")).encode("utf-8")
            self.send_response(429)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Retry-After", str(retry_after))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers(); self.wfile.write(body)
            return False
        if path != "/health" and not bearer_authorized(self, AUTH_TOKEN):
            body = json.dumps({"error": "authentication required"}, separators=(",", ":")).encode("utf-8")
            self.send_response(401)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("WWW-Authenticate", 'Bearer realm="Tellus Atlas Gateway"')
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers(); self.wfile.write(body)
            return False
        return True

    @staticmethod
    def coordinate(query) -> tuple[float, float] | None:
        try:
            lat, lon = float((query.get("lat") or [""])[0]), float((query.get("lon") or [""])[0])
            if not (math.isfinite(lat) and math.isfinite(lon) and -85.05112878 <= lat <= 85.05112878 and -180 <= lon <= 180):
                return None
            return lat, lon
        except ValueError:
            return None

    def do_GET(self):
        parsed = urlparse(self.path)
        if not self.request_gate(parsed.path):
            return
        query = parse_qs(parsed.query)
        if parsed.path == "/health":
            self.send_json({"ok": True, "version": VERSION, "entities": len(_runtime.knowledge_index.load()), "marine_features": len(_runtime.marine.load()), "wikimedia_fallback": WIKIMEDIA_FALLBACK, "auth": bool(AUTH_TOKEN), "tls": bool(TLS_CERT and TLS_KEY), "rate_limit_per_minute": RATE_LIMIT_PER_MINUTE})
            return

        if parsed.path == "/knowledge/nearby":
            coord = self.coordinate(query)
            if coord is None: self.send_json({"error": "invalid coordinate"}, 400); return
            lat, lon = coord; lang = (query.get("lang") or ["en"])[0][:24]
            result = _runtime.knowledge.cached_nearby(lat, lon, lang)
            if result is None: self.send_json({"error": "not found"}, 404); return
            image = result.get("image") if isinstance(result, dict) and isinstance(result.get("image"), dict) else None
            if image and str(image.get("url", "")).startswith("/"):
                image["url"] = public_base(self) + image["url"]
            self.send_json(result); return

        if parsed.path == "/knowledge/full":
            coord = self.coordinate(query)
            if coord is None: self.send_json({"error": "invalid coordinate"}, 400); return
            lat, lon = coord; lang = (query.get("lang") or ["en"])[0][:24]
            entity, _ = _runtime.knowledge_index.nearest(lat, lon)
            sections = _runtime.knowledge_content.local_sections(entity, lang) if entity else []
            if not sections and UPSTREAM:
                upstream = _runtime.knowledge.upstream_json("/knowledge/full?" + parsed.query)
                if upstream and isinstance(upstream.get("sections"), list): sections = upstream["sections"][:12]
            if not sections and WIKIMEDIA_FALLBACK:
                article = _runtime.knowledge.cached_nearby(lat, lon, lang) or {}
                try: sections = _runtime.knowledge_content.wikipedia_full(str(article.get("title", "")), lang)
                except Exception: sections = []
            if not sections: self.send_json({"sections": []}, 404); return
            self.send_json({"sections": sections}); return

        if parsed.path == "/media/nearby":
            coord = self.coordinate(query)
            if coord is None: self.send_json({"error": "invalid coordinate"}, 400); return
            lat, lon = coord; lang = (query.get("lang") or ["en"])[0][:24]
            include_videos = (query.get("videos") or ["0"])[0] in {"1", "true", "yes"}
            result = _local_media(
                lat, lon, lang, public_base(self), include_videos,
                nearest_entity=_runtime.knowledge_index.nearest, localized=localized, image_url=image_url,
            )
            if UPSTREAM and (len(result["photos"]) < 2 or (include_videos and not result["videos"])):
                upstream = upstream_json("/media/nearby?" + parsed.query) or {}
                result = _merge_media(result, upstream)
            if WIKIMEDIA_FALLBACK and len(result["photos"]) < 2:
                try: result = _merge_media(result, {"photos": _commons_nearby_photos(
                    lat, lon, read_json=_runtime.upstream_http.read_json, strip_html=strip_html, haversine=haversine
                ), "videos": []})
                except Exception as error: print(f"[atlas] Commons photo fallback failed: {error}")
            if WIKIMEDIA_FALLBACK and include_videos and not result["videos"]:
                try: result = _merge_media(result, {"photos": [], "videos": _commons_nearby_videos(
                    lat, lon, read_json=_runtime.upstream_http.read_json
                )})
                except Exception as error: print(f"[atlas] Commons video fallback failed: {error}")
            self.send_json(result); return

        if parsed.path in {"/search/suggest", "/search/find"}:
            q = (query.get("q") or [""])[0].strip()[:160]
            language = (query.get("lang") or ["en"])[0][:24]
            try: limit = max(1, min(10, int((query.get("limit") or ["6"])[0])))
            except ValueError: limit = 6
            if not q: self.send_json({"results": []}); return
            # /search/find is a submitted candidate search, not a first-result resolver.
            results = _runtime.knowledge_index.search(q, language, limit, localized)
            if not results and UPSTREAM:
                upstream = _runtime.knowledge.upstream_json(parsed.path + "?" + parsed.query) or {}
                if isinstance(upstream.get("results"), list): results = upstream["results"][:limit]
            self.send_json({"results": results}); return

        if parsed.path == "/geo/context":
            coord = self.coordinate(query)
            if coord is None: self.send_json({"error": "invalid coordinate"}, 400); return
            lat, lon = coord; lang = (query.get("lang") or ["en"])[0][:24]
            result = local_geo_context(lat, lon, lang)
            if result is None and UPSTREAM: result = _runtime.knowledge.upstream_json("/geo/context?" + parsed.query)
            if result is None: self.send_json({"error": "not found"}, 404); return
            self.send_json(result); return

        if parsed.path == "/subtitle/translate":
            target_url = (query.get("url") or [""])[0].strip()
            source_lang = (query.get("source") or ["auto"])[0][:24]
            target_lang = (query.get("target") or [""])[0][:24]
            if not target_url or not target_lang:
                self.send_json({"error": "missing subtitle url/target"}, 400); return
            try:
                validate_media_target(target_url, MEDIA_HOST_PATTERNS)
                body = _runtime.translation.translated_subtitle(target_url, source_lang, target_lang, translate_subtitle_document).encode("utf-8")
                if len(body) > MAX_SUBTITLE_BYTES:
                    raise ValueError("translated subtitle too large")
                self.send_bytes(body, "text/vtt; charset=utf-8", "public, max-age=86400"); return
            except Exception as error:
                self.send_json({"error": "subtitle translation failed", "detail": str(error)[:160]}, 502); return

        if parsed.path == "/media/proxy":
            target = (query.get("url") or [""])[0].strip()
            if not target: self.send_json({"error": "missing url"}, 400); return
            try:
                validate_media_target(target, MEDIA_HOST_PATTERNS)
            except Exception as error:
                self.send_json({"error": str(error)}, 403); return
            cached = _runtime.media_cache.find(target)
            if cached:
                path, content_type = cached; self.send_file(path, "public, max-age=86400", MAX_PROXY_BYTES, content_type); return
            lock = _runtime.media_fetch_locks[hash(target) % len(_runtime.media_fetch_locks)]
            with lock:
                cached = _runtime.media_cache.find(target)
                if cached:
                    path, content_type = cached; self.send_file(path, "public, max-age=86400", MAX_PROXY_BYTES, content_type); return
                try:
                    body, content_type = _runtime.media_proxy.fetch(target)
                    _runtime.media_cache.store(target, body, content_type)
                    _runtime.media_cache.prune(); self.send_bytes(body, content_type, "public, max-age=86400"); return
                except Exception as error:
                    self.send_json({"error": "media proxy fetch failed", "detail": str(error)[:160]}, 502); return

        if parsed.path.startswith("/media/"):
            relative = unquote(parsed.path[len("/media/"):]); path = safe_child(MEDIA_ROOT, relative)
            if path is None: self.send_error(400); return
            self.send_file(path, "public, max-age=604800", MAX_PROXY_BYTES); return

        if parsed.path.startswith("/tiles/"):
            relative = unquote(parsed.path[len("/tiles/"):])
            if not re.fullmatch(r"[A-Za-z0-9_./-]+\.png", relative) or ".." in relative.split("/"):
                self.send_error(400); return
            path = safe_child(TILE_ROOT, relative)
            if path is None: self.send_error(400); return
            if path.is_file(): self.send_file(path, "public, max-age=2592000"); return
            if UPSTREAM:
                tile_lock = _runtime.tile_fetch_locks[hash(relative) % len(_runtime.tile_fetch_locks)]
                with tile_lock:
                    if path.is_file(): self.send_file(path, "public, max-age=2592000"); return
                    try:
                        raw, content_type = _runtime.upstream_http.read_limited(UPSTREAM + "/tiles/" + relative, MAX_TILE_BYTES, "image/png")
                        if not content_type.startswith("image/"): raise ValueError("not image")
                        path.parent.mkdir(parents=True, exist_ok=True); temp = path.with_suffix(path.suffix + ".tmp")
                        temp.write_bytes(raw); temp.replace(path); self.send_file(path, "public, max-age=2592000"); return
                    except Exception: pass
            self.send_error(404); return

        self.send_error(404)


def main():
    for directory in (DATA_ROOT, TILE_ROOT, MEDIA_ROOT): directory.mkdir(parents=True, exist_ok=True)
    _runtime.media_cache.ensure_root()
    tls_enabled = bool(TLS_CERT and TLS_KEY)
    scheme = "https" if tls_enabled else "http"
    print(f"Tellus Atlas Gateway {VERSION} on {scheme}://{HOST}:{PORT}")
    print(f"data={DATA_ROOT}")
    if UPSTREAM: print(f"upstream={UPSTREAM}")
    if WIKIMEDIA_FALLBACK: print("Wikimedia fallback=enabled")
    if _runtime.translation.configured: print("translation endpoint=configured")
    print(f"media proxy allowlist={','.join(MEDIA_HOST_PATTERNS)}")
    print(f"auth={'enabled' if AUTH_TOKEN else 'disabled'} rate_limit={RATE_LIMIT_PER_MINUTE}/min burst={RATE_LIMIT_BURST}")
    public_bind = HOST not in {"127.0.0.1", "::1", "localhost"}
    if public_bind and not AUTH_TOKEN:
        print("[atlas] WARNING: public bind without ATLAS_AUTH_TOKEN; use authentication before Internet exposure")
    if public_bind and not tls_enabled and not (TRUST_REVERSE_PROXY and PUBLIC_BASE.lower().startswith("https://")):
        print("[atlas] WARNING: public bind without TLS; configure ATLAS_TLS_CERT/ATLAS_TLS_KEY or an HTTPS reverse proxy")
    server = AtlasHTTPServer((HOST, PORT), Handler)
    if tls_enabled:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.load_cert_chain(TLS_CERT, TLS_KEY)
        server.socket = context.wrap_socket(server.socket, server_side=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
