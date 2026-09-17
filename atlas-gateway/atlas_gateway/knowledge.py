from __future__ import annotations

from collections import OrderedDict
from typing import Callable
from urllib.parse import urlencode
import copy
import re
import threading
import time

from .knowledge_index import KnowledgeIndex


def wiki_lang(lang: str) -> str:
    value = (lang or "en").lower().replace("-", "_")
    base = value.split("_", 1)[0]
    return base if re.fullmatch(r"[a-z]{2,3}", base) else "en"


class KnowledgeService:
    """Application-level local/upstream/Wikimedia knowledge orchestration.

    The index owns local spatial/search state. This service owns response normalization,
    upstream fallback ordering and the bounded nearby-response cache while network I/O remains
    injected by the gateway composition root.
    """

    def __init__(
        self,
        index: KnowledgeIndex,
        *,
        localized: Callable[[object, str], str],
        image_url: Callable[[str], str],
        read_json: Callable[[str], dict],
        response_cache: OrderedDict[str, tuple[float, object]],
        lock: threading.RLock,
        upstream: str,
        wikimedia_fallback: bool,
        cache_seconds: int,
        max_response_cache: int,
    ):
        self.index = index
        self._localized = localized
        self._image_url = image_url
        self._read_json = read_json
        self._response_cache = response_cache
        self._lock = lock
        self._upstream = upstream
        self._wikimedia_fallback = wikimedia_fallback
        self._cache_seconds = cache_seconds
        self._max_response_cache = max_response_cache

    def normalize_local_entity(self, entity: dict, lang: str, distance: float) -> dict:
        image = entity.get("image") if isinstance(entity.get("image"), dict) else {}
        facts = []
        for fact in entity.get("facts", []):
            if not isinstance(fact, dict):
                continue
            label = self._localized(fact.get("label", ""), lang)
            value = self._localized(fact.get("value", ""), lang)
            if label and value:
                facts.append({"label": label, "value": value})
        return {
            "id": str(entity.get("id", "local")),
            "title": self._localized(entity.get("title", ""), lang),
            "description": self._localized(entity.get("description", ""), lang),
            "summary": self._localized(entity.get("summary", ""), lang),
            "latitude": float(entity.get("latitude")),
            "longitude": float(entity.get("longitude")),
            "distance_m": round(distance, 1),
            "image": {
                "url": self._image_url(image.get("url", "")),
                "caption": self._localized(image.get("caption", ""), lang),
                "author": str(image.get("author", "")),
                "license": str(image.get("license", "")),
            },
            "facts": facts,
            "source_name": str(entity.get("source_name", "Tellus Atlas")),
            "source_url": str(entity.get("source_url", "")),
        }

    def nearest_local(self, lat: float, lon: float, lang: str) -> dict | None:
        entity, distance = self.index.nearest(lat, lon)
        if entity is None:
            return None
        result = self.normalize_local_entity(entity, lang, distance)
        result["match_radius_m"] = float(entity.get("radius_m", 10000.0))
        return result

    def wikimedia_nearby(self, lat: float, lon: float, lang: str) -> dict | None:
        host = f"{wiki_lang(lang)}.wikipedia.org"
        params = {
            "action": "query", "format": "json", "formatversion": "2", "generator": "geosearch",
            "ggsnamespace": "0", "ggslimit": "8", "ggsradius": "10000", "ggscoord": f"{lat:.6f}|{lon:.6f}",
            "prop": "coordinates|pageimages|pageterms|extracts|info", "piprop": "thumbnail|name", "pithumbsize": "640",
            "wbptterms": "description", "exintro": "1", "explaintext": "1", "exchars": "1200", "inprop": "url",
        }
        data = self._read_json(f"https://{host}/w/api.php?{urlencode(params)}")
        pages = [p for p in data.get("query", {}).get("pages", []) if isinstance(p, dict)]
        if not pages:
            return None
        page = min(pages, key=lambda p: p.get("index", 10**9))
        coords = page.get("coordinates") or []
        point = coords[0] if coords and isinstance(coords[0], dict) else {}
        title = str(page.get("title", "")).strip()
        if not title:
            return None
        terms = page.get("terms") or {}
        descriptions = terms.get("description") or []
        return {
            "id": f"wikipedia:{page.get('pageid', 0)}", "title": title,
            "description": str(descriptions[0]) if descriptions else "",
            "summary": re.sub(r"\s+", " ", str(page.get("extract", ""))).strip(),
            "latitude": float(point.get("lat", lat)), "longitude": float(point.get("lon", lon)),
            "image": {"url": str((page.get("thumbnail") or {}).get("source", "")), "caption": "", "author": "", "license": ""},
            "facts": [], "source_name": "Wikipedia", "source_url": str(page.get("fullurl", "")),
        }

    def upstream_json(self, path: str, require_title: bool = False) -> dict | None:
        if not self._upstream:
            return None
        try:
            value = self._read_json(self._upstream + path)
            if require_title and not value.get("title"):
                return None
            return value
        except Exception:
            return None

    def cached_nearby(self, lat: float, lon: float, lang: str) -> dict | None:
        key = f"knowledge:{lang}:{lat:.4f}:{lon:.4f}"
        now = time.time()
        with self._lock:
            cached = self._response_cache.get(key)
            if cached and cached[1] is not None and now - cached[0] < self._cache_seconds:
                self._response_cache.move_to_end(key)
                return copy.deepcopy(cached[1])
            if cached:
                self._response_cache.pop(key, None)
        result = self.nearest_local(lat, lon, lang)
        if result is None and self._upstream:
            result = self.upstream_json(
                f"/knowledge/nearby?{urlencode({'lat': f'{lat:.6f}', 'lon': f'{lon:.6f}', 'lang': lang})}",
                True,
            )
        if result is None and self._wikimedia_fallback:
            try:
                result = self.wikimedia_nearby(lat, lon, lang)
            except Exception:
                result = None
        # Preserve legacy behavior: misses are never cached because explicit Retry must be able to
        # immediately escape a transient upstream/network failure.
        if result is not None:
            with self._lock:
                self._response_cache[key] = (now, copy.deepcopy(result))
                self._response_cache.move_to_end(key)
                while len(self._response_cache) > self._max_response_cache:
                    self._response_cache.popitem(last=False)
        return result
