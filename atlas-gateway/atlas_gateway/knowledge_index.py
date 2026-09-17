from __future__ import annotations

from difflib import SequenceMatcher
from pathlib import Path
from typing import Callable
import json
import math
import os
import threading

from .geo import haversine, normalize_text


def _all_localized_strings(value) -> list[str]:
    if isinstance(value, str):
        return [value]
    if isinstance(value, list):
        return [str(x) for x in value if isinstance(x, (str, int, float))]
    if isinstance(value, dict):
        return [str(x) for x in value.values() if isinstance(x, (str, int, float))]
    return []


def search_score(query: str, name: str) -> int:
    q, n = normalize_text(query), normalize_text(name)
    if not q or not n:
        return 0
    if q == n:
        return 1000
    if n.startswith(q):
        return 850 - min(180, len(n) - len(q))
    pos = n.find(q)
    if pos >= 0:
        return 620 - min(160, pos)
    if len(q) >= 3:
        ratio = SequenceMatcher(None, q, n).ratio()
        if ratio >= 0.66:
            return int(450 * ratio)
    return 0


def entity_context(entity: dict, lang: str, localized: Callable[[object, str], str]) -> str:
    explicit = localized(entity.get("context", ""), lang)
    if explicit:
        return explicit
    parts = []
    for key in ("continent", "country", "admin1", "admin2", "admin3", "town", "village"):
        value = localized(entity.get(key, ""), lang)
        if value and value not in parts:
            parts.append(value)
    return " / ".join(parts)


class KnowledgeIndex:
    def __init__(
        self,
        path: Path,
        *,
        lock: threading.RLock | None = None,
        on_reload: Callable[[], None] | None = None,
    ):
        self.path = path
        self._lock = lock or threading.RLock()
        self._on_reload = on_reload or (lambda: None)
        self._mtime = -1.0
        self._entities: list[dict] = []
        self._buckets: dict[tuple[int, int], list[dict]] = {}
        self._large_entities: list[dict] = []
        self._search_rows: list[tuple[dict, list[str]]] = []

    @classmethod
    def from_environment(
        cls,
        data_root: Path,
        *,
        lock: threading.RLock | None = None,
        on_reload: Callable[[], None] | None = None,
    ) -> "KnowledgeIndex":
        path = Path(os.environ.get("ATLAS_KNOWLEDGE_FILE", data_root / "knowledge" / "entities.json")).resolve()
        return cls(path, lock=lock, on_reload=on_reload)

    def load(self) -> list[dict]:
        try:
            stat = self.path.stat()
        except OSError:
            # Preserve legacy behavior: a temporarily missing file returns an empty load result
            # without discarding the last successfully prepared in-memory index.
            return []
        with self._lock:
            if stat.st_mtime == self._mtime:
                return self._entities
            try:
                raw = json.loads(self.path.read_text(encoding="utf-8"))
                values = raw.get("entities", raw) if isinstance(raw, dict) else raw
                entities = [v for v in values if isinstance(v, dict)] if isinstance(values, list) else []
                buckets: dict[tuple[int, int], list[dict]] = {}
                large: list[dict] = []
                rows: list[tuple[dict, list[str]]] = []
                for entity in entities:
                    try:
                        e_lat, e_lon = float(entity["latitude"]), float(entity["longitude"])
                        radius = max(0.0, float(entity.get("radius_m", 10000.0)))
                    except (KeyError, TypeError, ValueError):
                        continue
                    if not (-85.05112878 <= e_lat <= 85.05112878 and -180 <= e_lon <= 180):
                        continue
                    if radius > 150000.0:
                        large.append(entity)
                    else:
                        buckets.setdefault((math.floor(e_lat), math.floor(e_lon)), []).append(entity)
                    names = []
                    names.extend(_all_localized_strings(entity.get("title")))
                    names.extend(_all_localized_strings(entity.get("aliases")))
                    names = list(dict.fromkeys(n.strip() for n in names if n and n.strip()))
                    rows.append((entity, names))
                self._entities = entities
                self._buckets = buckets
                self._large_entities = large
                self._search_rows = rows
                self._mtime = stat.st_mtime
                self._on_reload()
            except Exception as error:
                # Keep the last successfully prepared index. Knowledge files are commonly replaced
                # by another process, and readers can otherwise observe a partially-written JSON
                # file and transiently erase the entire in-memory encyclopedia.
                print(f"[atlas] failed to load knowledge file; keeping last known good index: {error}")
                self._mtime = stat.st_mtime
            return self._entities

    def candidates(self, lat: float, lon: float) -> list[dict]:
        self.load()
        lat_span = 2
        cos_lat = max(0.05, abs(math.cos(math.radians(lat))))
        lon_span = min(180, math.ceil(2.0 / cos_lat))
        candidates: list[dict] = list(self._large_entities)
        seen = {id(entity) for entity in candidates}
        for lat_bucket in range(max(-86, math.floor(lat) - lat_span), min(85, math.floor(lat) + lat_span) + 1):
            for raw_lon_bucket in range(math.floor(lon) - lon_span, math.floor(lon) + lon_span + 1):
                lon_bucket = ((raw_lon_bucket + 180) % 360) - 180
                for entity in self._buckets.get((lat_bucket, lon_bucket), ()):
                    marker = id(entity)
                    if marker not in seen:
                        seen.add(marker)
                        candidates.append(entity)
        return candidates

    def nearest(self, lat: float, lon: float) -> tuple[dict | None, float]:
        best, best_distance = None, float("inf")
        for entity in self.candidates(lat, lon):
            try:
                e_lat, e_lon = float(entity["latitude"]), float(entity["longitude"])
                radius = max(0.0, float(entity.get("radius_m", 10000.0)))
            except (KeyError, TypeError, ValueError):
                continue
            distance = haversine(lat, lon, e_lat, e_lon)
            if distance <= radius and distance < best_distance:
                best, best_distance = entity, distance
        return best, best_distance

    def search(
        self,
        query: str,
        lang: str,
        limit: int,
        localized: Callable[[object, str], str],
    ) -> list[dict]:
        self.load()
        scored = []
        for entity, names in self._search_rows:
            best = max((search_score(query, name) for name in names), default=0)
            if best <= 0:
                continue
            priority = int(entity.get("priority", 50) or 50)
            scored.append((best + min(100, max(0, priority)), entity))
        scored.sort(key=lambda x: -x[0])
        results = []
        seen = set()
        for _, entity in scored:
            try:
                lat, lon = float(entity["latitude"]), float(entity["longitude"])
            except Exception:
                continue
            key = (round(lat, 4), round(lon, 4))
            if key in seen:
                continue
            seen.add(key)
            result = {
                "name": localized(entity.get("title", ""), lang),
                "context": entity_context(entity, lang, localized),
                "latitude": lat,
                "longitude": lon,
            }
            for field in ("continent", "country", "admin1", "admin2", "admin3", "town", "village"):
                result[field] = localized(entity.get(field, ""), lang)
            results.append(result)
            if len(results) >= limit:
                break
        return results
