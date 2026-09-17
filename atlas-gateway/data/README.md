# Atlas data directory (0.0.1)

The gateway intentionally ships without large third-party datasets. The core mod stays small; operators add only the regional or licensed data they need.

- `knowledge/entities.json`: optional local knowledge index. Start from `knowledge/entities.example.json`. It supports overview text, facts, precise `geo_context`, multiple `photos`, lazy full `sections`, `videos`, and explicit `web_sources`.
- `connectors/sources.json`: optional whitelist for the conservative web extractor. Start from `connectors/sources.example.json`. A source is crawled only when both the connector and the entity explicitly opt in. `display_mode=full_text` should be used only when the operator has permission to redisplay the text.
- `geo/marine.geojson`: optional compact ocean/sea polygons prepared from a trusted source. The repository does not redistribute a large external marine dataset.
- `media/`: locally hosted images/thumbnails. Use `media:<relative-file>` in entity data.
- `tiles/`: optional pre-generated PNG Web-Mercator tile pyramids.
- `cache/media/`: bounded runtime cache used by the image reachability proxy.

## Why the data is not bundled

A global village-level gazetteer, scientific marine polygons, encyclopedia dumps, and video codecs would make the client unnecessarily large. Tellus Minimap therefore ships a small built-in world search index and keeps high-detail datasets on the optional Gateway or in user-installed regional gazetteer packs.
## Town/village search note

Client submitted searches can fall back to structured Nominatim address results and always require explicit candidate selection. For offline/autocomplete coverage, install a regional gazetteer pack or operate the Gateway with appropriate settlement data. Popular datasets often use population `0` for small settlements with unknown population, so filter carefully when excluding villages and hamlets.
