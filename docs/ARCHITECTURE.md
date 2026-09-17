# Tellus Minimap architecture boundaries

This document describes the main ownership boundaries in the project. It is a maintenance guide, not a requirement to split every large class or file.

## Client Java

### Tile runtime

`SlippyMapTileCache` is the public process-wide cache facade. It may coordinate `TileBackend` and
public disk-cache operations, but the extracted implementation owners remain separate:

- `TileBackend` — lease, generation and load orchestration;
- `TileDiskCache` — disk freshness, clear/prune and disk generation barrier;
- `TileHttpClient` — tile HTTP connection lifecycle and cancellation;
- `TileFailurePolicy` — retry/circuit/stale failure state;
- `TileLoadScheduler` — viewport priority and bounded load scheduling;
- `TileTextureStore` — in-memory tile cache and texture eviction lifecycle.

Do not move HTTP, failure, scheduler or texture-store state back into `SlippyMapTileCache` merely to
reduce the number of classes.

### Atlas and configuration

`client.config` is application configuration infrastructure. It must not depend on Atlas runtime or
minimap runtime state.

The Atlas service/core package must not depend on the minimap domain. Atlas UI may use a navigation
model where necessary, but service/runtime preferences belong to `ClientAtlasState` and lifecycle
coordination belongs to `AtlasSession`.

`GeoKnowledgeService` clears only its own caches/requests. Cross-service Atlas reset is owned by
`AtlasSession`.

## Atlas Gateway

`server.py` is the HTTP composition root. The process-wide object graph is represented explicitly by
the frozen `GatewayRuntime` dataclass.

Subsystem modules must not import `server.py` back. The `atlas_gateway` internal module dependency
graph must remain acyclic. Cross-subsystem cooperation should normally be supplied through
constructor/callback injection rather than hidden module globals.

Current subsystem owners include:

- `geo.py` — pure geometry;
- `security.py` — target validation, bearer auth and rate limiting;
- `upstream_http.py` — ordinary bounded outbound HTTP/JSON;
- `subtitles.py` — subtitle document transformation;
- `translation.py` — translation/subtitle network and cache lifecycle;
- `media_cache.py` — media proxy disk cache;
- `media_proxy.py` — media proxy network fetch;
- `marine.py` — marine GeoJSON index;
- `knowledge_index.py` — local knowledge/search index;
- `knowledge.py` — nearby knowledge fallback/cache orchestration;
- `knowledge_content.py` — long-form knowledge content;
- `media.py` — media discovery/filter/merge.

Thin functions in `server.py` may remain as compatibility facades, but production Handler paths
should use the real runtime subsystems directly.
