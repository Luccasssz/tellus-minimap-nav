# Tellus Atlas Gateway 0.0.1

The Atlas Gateway is optional. It keeps heavy data, network routing, web extraction and translation out of the Minecraft client so the core mod stays small and responsive.

## Start

```bash
python server.py
```

Defaults to `127.0.0.1:8787`. The implementation uses only the Python standard library.

## Core endpoints

| Endpoint | Purpose |
| --- | --- |
| `/health` | version / loaded-data status |
| `/knowledge/nearby?lat=&lon=&lang=` | compact overview |
| `/knowledge/full?lat=&lon=&lang=` | lazy long-form sections |
| `/media/nearby?lat=&lon=&lang=&videos=0/1` | scenery photos and optional video metadata |
| `/media/proxy?url=` | allowlisted, SSRF-hardened image transport/cache |
| `/search/suggest?q=&lang=&limit=` | autocomplete |
| `/search/find?q=&lang=` | submitted search |
| `/geo/context?lat=&lon=&lang=` | precise locality / marine hierarchy |
| `/subtitle/translate?url=&source=&target=` | allowlisted, timing-preserving lazy subtitle translation |
| `/media/<path>` | operator-hosted media |
| `/tiles/<path>.png` | optional operator-hosted map tiles |

## Environment

Common variables:

```text
ATLAS_HOST=127.0.0.1
ATLAS_PORT=8787
ATLAS_DATA_ROOT=/path/to/data
ATLAS_UPSTREAM=https://another-atlas.example.net
ATLAS_PUBLIC_BASE=https://atlas.example.net
ATLAS_AUTH_TOKEN=replace-with-a-long-random-secret
ATLAS_RATE_LIMIT_PER_MINUTE=600
ATLAS_RATE_LIMIT_BURST=120
ATLAS_TRUST_REVERSE_PROXY=0
ATLAS_TLS_CERT=/path/to/fullchain.pem
ATLAS_TLS_KEY=/path/to/privkey.pem
ATLAS_WIKIMEDIA_FALLBACK=1
ATLAS_MEDIA_PROXY_HOSTS=images.example.org,*.cdn.example.org
ATLAS_MEDIA_CACHE_BYTES=134217728
ATLAS_NETWORK_CONCURRENCY=8
ATLAS_TRANSLATE_ENDPOINT=http://127.0.0.1:5000/translate
ATLAS_TRANSLATE_API_KEY=
```

A regional Gateway is not country-specific. Deploy one wherever it improves latency/reachability and configure the client with `atlas_region` or `media_proxy`.

## Internet-facing deployment security

The reference server remains loopback-first. If it is reachable from the Internet, configure the deployment as a real service rather than exposing the default development endpoint directly.

- Set `ATLAS_AUTH_TOKEN` to a strong random value. All endpoints except `/health` then require `Authorization: Bearer <token>`. The Minecraft client resolves the matching value from the unified credential key `tellusminimap.atlas.token`; do not store it in `tellus-minimap.json` or commit it to a modpack.
- Terminate HTTPS at a trusted reverse proxy, or set both `ATLAS_TLS_CERT` and `ATLAS_TLS_KEY` to enable the server's built-in TLS (TLS 1.2 minimum). A reverse proxy is the preferred production topology.
- Keep `ATLAS_TRUST_REVERSE_PROXY=0` unless the Gateway can only be reached through a proxy you control. When enabled, `X-Forwarded-For` and `X-Forwarded-Proto` become trusted input for rate limiting/public URL construction.
- Tune `ATLAS_RATE_LIMIT_PER_MINUTE` and `ATLAS_RATE_LIMIT_BURST` for your audience. Limits are per observed client address and are deliberately bounded in memory.
- Set `ATLAS_PUBLIC_BASE` explicitly on public deployments so generated media URLs do not depend on request `Host` headers.
- Keep upstream translator/API keys server-side. Never expose them through client settings or project downloads.

`/health` intentionally stays unauthenticated for health checks and reports whether auth, TLS, and rate limiting are enabled without revealing credentials.

**Subtitle note:** the optional translated-subtitle track is consumed by an independently installed video backend. A backend that directly fetches a protected Atlas subtitle URL must support the configured bearer credential; otherwise native subtitle tracks remain usable and translated tracks may fail closed under Gateway authentication.

## Reachability-aware image delivery

The client normally tries a direct image URL first. If a host cannot be reached, it remembers the failure briefly and promotes configured Gateway proxy candidates. This lets a Wikimedia photo, for example, be delivered through a reachable regional Gateway without making every user route through that Gateway.

`/media/proxy` is intentionally constrained:

- HTTP/HTTPS only, ports 80/443;
- hostname must match a configured allowlist;
- DNS targets must be globally routable;
- each redirect is validated again;
- only `image/*` is accepted;
- 8 MiB response cap;
- bounded disk cache.

Add extra approved domains with `ATLAS_MEDIA_PROXY_HOSTS`. Do not expose it as a generic URL proxy.

## Knowledge data

Copy `data/knowledge/entities.example.json` to `data/knowledge/entities.json` and populate only content you are allowed to display. The entity model can carry:

- localized title/aliases/summary/facts;
- precise `geo_context` including town/village and ocean/sea;
- multiple `photos` with provenance and confidence; set `official: true` for licensed government/tourism/park/official photography so it is ranked before general imagery;
- lazy `sections` with source language/license;
- video metadata and subtitle tracks;
- explicit `web_sources` references.

## Whitelist web extractor

`web_extract.py` is not a general crawler. To use it:

1. copy `data/connectors/sources.example.json` to `data/connectors/sources.json`;
2. register a host/path and choose `display_mode`;
3. attach a `web_sources` item to a specific entity.

The extractor checks hostname/IPs and redirects, respects `robots.txt` by default, caps HTML/text size, caches results, extracts article-like headings/paragraphs, and preserves source metadata. `full_text` should only be enabled when license/permission permits redisplay. Prefer an official API over HTML extraction whenever one exists.

## Translation

If `ATLAS_TRANSLATE_ENDPOINT` is configured with a LibreTranslate-compatible JSON endpoint, full encyclopedia sections whose source language differs from the requested game language can be translated lazily. The same adapter powers `/subtitle/translate`: source SRT/WebVTT cues are fetched only from the media allowlist, translated in small batches, and re-emitted as WebVTT with the original cue timing. Translation failure never blocks the original knowledge response or native subtitle tracks.

Geographic names should be stored in authoritative localized fields whenever possible rather than machine-translated. The client/Gateway use provider-localized names before translation. The client-side `translation_gateway` setting points to this Atlas Gateway base URL; translator API keys remain server-side.

## Marine context

The Gateway reads `data/geo/marine.geojson` when present. Operators may prepare this optional
GeoJSON from a trusted polygon dataset. No large marine dataset is bundled in the repository.

## Wikimedia fallback

With `ATLAS_WIKIMEDIA_FALLBACK=1`, the Gateway may use Wikipedia/Wikimedia APIs for missing overview, scenery and video metadata. It rejects obvious map/flag/logo/portrait/selfie-like image candidates and favors nearby landscape-oriented images. Keep source/license attribution in production datasets and comply with upstream terms.

## Photo source priority

For production deployments, put geographically verified, reusable photography from official government, tourism, park or public-archive sources into an entity's `photos` list and mark those entries with `official: true`. The Gateway gives them the highest media confidence after rejecting obvious maps, flags, diagrams and similar non-scenery artwork. The client then falls back to Wikimedia Commons and finally Openverse (CC0/Public Domain/CC BY/CC BY-SA) when configured Atlas photography is not available. Arbitrary copyright-unclear web images are not redistributed.
