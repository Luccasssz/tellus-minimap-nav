"""Reloadable local marine polygon index for the Atlas Gateway."""
from __future__ import annotations

from pathlib import Path
from collections.abc import Callable
import json
import os
import threading

from atlas_gateway.geo import geometry_bbox, point_in_polygon


Localize = Callable[[object, str], str]


class MarineIndex:
    """Owns the optional GeoJSON marine index and its reload-on-mtime lifecycle."""

    def __init__(self, path: Path):
        self.path = path.resolve()
        self._lock = threading.RLock()
        self._mtime = -1.0
        self._features: list[dict] = []

    @classmethod
    def from_environment(cls, data_root: Path) -> "MarineIndex":
        path = Path(os.environ.get("ATLAS_MARINE_FILE", data_root / "geo" / "marine.geojson"))
        return cls(path)

    def load(self) -> list[dict]:
        try:
            stat = self.path.stat()
        except OSError:
            return []
        with self._lock:
            if stat.st_mtime == self._mtime:
                return self._features
            try:
                root = json.loads(self.path.read_text(encoding="utf-8"))
                features = root.get("features", []) if isinstance(root, dict) else []
                prepared = []
                for feature in features:
                    if not isinstance(feature, dict):
                        continue
                    geom = feature.get("geometry") or {}
                    if geom.get("type") not in {"Polygon", "MultiPolygon"}:
                        continue
                    coords = geom.get("coordinates")
                    bbox = feature.get("bbox") or geometry_bbox(coords)
                    if bbox:
                        prepared.append({
                            "geometry": geom,
                            "properties": feature.get("properties") or {},
                            "bbox": bbox,
                        })
                self._features, self._mtime = prepared, stat.st_mtime
            except Exception as error:
                print(f"[atlas] failed to load marine file: {error}")
                self._features, self._mtime = [], stat.st_mtime
            return self._features

    def context(self, lat: float, lon: float, lang: str, localize: Localize) -> dict | None:
        matches = []
        for feature in self.load():
            minx, miny, maxx, maxy = feature["bbox"]
            if not (minx <= lon <= maxx and miny <= lat <= maxy):
                continue
            geom = feature["geometry"]
            polygons = geom["coordinates"] if geom["type"] == "MultiPolygon" else [geom["coordinates"]]
            if any(point_in_polygon(lon, lat, polygon) for polygon in polygons):
                props = feature["properties"]
                ocean = localize(props.get("ocean", props.get("parent_ocean", "")), lang)
                sea = localize(props.get("sea", props.get("name", "")), lang)
                area = abs((maxx - minx) * (maxy - miny))
                matches.append((area, ocean, sea))
        if not matches:
            return None
        matches.sort(key=lambda item: item[0])
        _, ocean, sea = matches[0]
        if sea == ocean:
            sea = ""
        return {
            "water": True,
            "continent": "",
            "country": "",
            "admin1": "",
            "admin2": "",
            "admin3": "",
            "town": "",
            "village": "",
            "neighbourhood": "",
            "ocean": ocean,
            "sea": sea,
            "provider": "Tellus Marine Index",
        }
