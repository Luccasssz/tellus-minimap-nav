"""Explicit composition container for Atlas Gateway runtime subsystems."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any


@dataclass(frozen=True)
class GatewayRuntime:
    """Process-wide subsystem graph assembled by ``server.py``.

    The reference server remains the composition root, while this container makes shared
    lifecycle/concurrency ownership explicit and keeps compatibility facades from becoming the
    internal dependency graph again.
    """

    lock: Any
    response_cache: Any
    network_slots: Any
    no_redirect_opener: Any
    tile_fetch_locks: tuple[Any, ...]
    media_fetch_locks: tuple[Any, ...]
    upstream_http: Any
    rate_limiter: Any
    knowledge_index: Any
    knowledge: Any
    knowledge_content: Any
    marine: Any
    translation: Any
    media_cache: Any
    media_proxy: Any
