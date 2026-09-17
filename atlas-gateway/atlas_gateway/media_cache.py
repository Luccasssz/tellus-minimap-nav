"""Bounded on-disk cache for Atlas Gateway media proxy responses."""
from __future__ import annotations

import hashlib
import mimetypes
import os
from pathlib import Path


class MediaDiskCache:
    """Owns media-proxy cache paths, MIME metadata, lookup/touch, and bounded pruning."""

    _EXTENSIONS = {
        "image/jpeg": ".jpg",
        "image/png": ".png",
        "image/gif": ".gif",
        "image/webp": ".webp",
    }
    _META_SUFFIX = ".meta"

    def __init__(self, root: Path, max_bytes: int, max_entry_bytes: int) -> None:
        self.root = root.resolve()
        self.max_bytes = max_bytes
        self.max_entry_bytes = max_entry_bytes

    @classmethod
    def from_environment(cls, data_root: Path, max_entry_bytes: int) -> "MediaDiskCache":
        root = Path(os.environ.get("ATLAS_MEDIA_CACHE_ROOT", data_root / "cache" / "media")).resolve()
        max_bytes = int(os.environ.get("ATLAS_MEDIA_CACHE_BYTES", str(128 * 1024 * 1024)))
        return cls(root, max_bytes, max_entry_bytes)

    def ensure_root(self) -> None:
        self.root.mkdir(parents=True, exist_ok=True)

    def path_for(self, url: str, content_type: str = "") -> Path:
        digest = hashlib.sha256(url.encode("utf-8")).hexdigest()
        normalized = self._normalize_content_type(content_type)
        extension = self._EXTENSIONS.get(normalized)
        if extension is None and normalized.startswith("image/"):
            extension = mimetypes.guess_extension(normalized, strict=False)
            if extension == ".jpe":
                extension = ".jpg"
        if not extension or len(extension) > 12 or any(ch not in ".abcdefghijklmnopqrstuvwxyz0123456789" for ch in extension.lower()):
            extension = ".bin"
        return self.root / digest[:2] / (digest + extension)

    def store(self, url: str, body: bytes, content_type: str) -> Path:
        if not body or len(body) > self.max_entry_bytes:
            raise ValueError("media cache entry is empty or too large")
        normalized = self._normalize_content_type(content_type)
        if not normalized.startswith("image/"):
            raise ValueError("media cache content type is not an image")
        path = self.path_for(url, normalized)
        path.parent.mkdir(parents=True, exist_ok=True)
        meta = self._metadata_path(path)
        body_temp = path.with_suffix(path.suffix + ".tmp")
        meta_temp = meta.with_suffix(meta.suffix + ".tmp")
        body_temp.write_bytes(body)
        meta_temp.write_text(normalized, encoding="utf-8")
        body_temp.replace(path)
        meta_temp.replace(meta)
        digest = path.name.split(".", 1)[0]
        for sibling in path.parent.glob(digest + ".*"):
            if sibling in {path, meta} or sibling.name.endswith(".tmp"):
                continue
            try:
                sibling.unlink()
            except OSError:
                pass
        return path

    def find(self, url: str) -> tuple[Path, str] | None:
        digest = hashlib.sha256(url.encode("utf-8")).hexdigest()
        directory = self.root / digest[:2]
        if not directory.is_dir():
            return None
        matches = [
            path for path in directory.glob(digest + ".*")
            if path.is_file() and not path.name.endswith(self._META_SUFFIX) and not path.name.endswith(".tmp")
        ]
        if not matches:
            return None
        try:
            path = max(matches, key=lambda candidate: candidate.stat().st_mtime)
        except OSError:
            return None
        try:
            stat = path.stat()
            if stat.st_size <= 0 or stat.st_size > self.max_entry_bytes:
                return None
            os.utime(path, None)
            meta = self._metadata_path(path)
            if meta.is_file():
                os.utime(meta, None)
                content_type = self._normalize_content_type(meta.read_text(encoding="utf-8"))
                if content_type.startswith("image/"):
                    return path, content_type
        except OSError:
            return None
        return path, mimetypes.guess_type(path.name)[0] or "application/octet-stream"

    def prune(self) -> None:
        try:
            files = [
                path for path in self.root.rglob("*")
                if path.is_file() and not path.name.endswith(self._META_SUFFIX) and not path.name.endswith(".tmp")
            ]
            total = sum(path.stat().st_size for path in files)
            if total <= self.max_bytes:
                return
            files.sort(key=lambda path: path.stat().st_mtime)
            for path in files:
                if total <= self.max_bytes * 0.85:
                    break
                try:
                    size = path.stat().st_size
                    path.unlink()
                    self._metadata_path(path).unlink(missing_ok=True)
                    total -= size
                except OSError:
                    pass
        except OSError:
            pass

    @classmethod
    def _metadata_path(cls, path: Path) -> Path:
        return path.with_name(path.name + cls._META_SUFFIX)

    @staticmethod
    def _normalize_content_type(content_type: str) -> str:
        return (content_type or "").split(";", 1)[0].strip().lower()
