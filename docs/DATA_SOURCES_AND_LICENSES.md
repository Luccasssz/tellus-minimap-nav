# Data sources, attribution, provider terms and release responsibilities

This document describes Tellus Minimap's **implementation boundaries**, not legal advice. Provider policies and licenses can change independently of the mod. A release maintainer must re-check the linked authoritative pages before publishing a new build or enabling a new default provider.

## Design rule

Tellus prefers official APIs and reusable/open-data sources. It does not assume that a publicly reachable webpage is automatically safe to crawl, copy, redistribute or cache. Where permissions are uncertain, the client fails closed or opens an external source/search page instead of reproducing the third-party content.

Secrets are stored through the local credential store and are not rendered back in plaintext after saving. Raw endpoints remain expert settings.

## BigDataCloud

Tellus uses BigDataCloud only as an **optional keyed server-side reverse-geocoding accelerator** for arbitrary Minecraft map/navigation coordinates.

The free no-key client endpoint is **not** used for map clicks, stored coordinates or another user's position. BigDataCloud's free-client fair-use policy states that it is for the calling device's current coordinates obtained with permission and that server/pre-stored/third-party coordinates must use the server-side Reverse Geocoding API instead.

Authoritative references:

- Fair use: https://www.bigdatacloud.com/docs/article/fair-use-policy-for-free-client-side-reverse-geocoding-api
- Authentication: https://www.bigdatacloud.com/docs/authentication
- Reverse geocoding product/docs: https://www.bigdatacloud.com/reverse-geocoding

Release action: verify the keyed endpoint, authentication header and current quota/terms before publishing. Do not “optimize” by swapping to `reverse-geocode-client` for arbitrary map points.

## OpenStreetMap / Nominatim / Photon / map tiles

Tellus keeps provider attribution visible on the full map. Public geocoders are bounded by caching, cancellation and backoff.

The public Nominatim service is used only for submitted search/reverse-geocode repair; it is not used for per-keystroke autocomplete. Its usage policy requires light use and explicitly disallows client-side autocomplete against the public instance.

Authoritative references:

- Nominatim policy: https://operations.osmfoundation.org/policies/nominatim/
- OpenStreetMap copyright/attribution: https://www.openstreetmap.org/copyright
- Photon source/docs: https://github.com/komoot/photon

Release action: preserve attribution required by every configured tile source. For high-volume deployments, prefer an operator-controlled geocoder/gateway rather than assuming public demo capacity.

## AMap / 高德

AMap integration is optional and intended as a mainland-China search/place-name enhancement. Tellus stores only the user's configured Web Service key and uses it through the provider integration; it does not bundle a project key.

Authoritative reference:

- Web Service guide: https://lbs.amap.com/api/webservice/guide/api/georegeo
- Input tips/search documentation: https://lbs.amap.com/api/webservice/guide/api-advanced/inputtips

Release action: verify the current service terms, quota, key restrictions and coordinate-system requirements. Do not publish a shared private key in the jar.

## Wikimedia / Wikipedia / Wikimedia Commons

Wikimedia APIs and Commons metadata are the preferred global/open encyclopedia and media lanes where available. Tellus retains source/author/license fields when a provider supplies them and does not treat a Commons file as public-domain merely because it is downloadable.

Authoritative references:

- MediaWiki API etiquette: https://www.mediawiki.org/wiki/API:Etiquette
- Wikimedia Commons reuse: https://commons.wikimedia.org/wiki/Commons:Reusing_content_outside_Wikimedia

Release action: preserve source, author and license metadata in UI/exported metadata. Respect the license of each individual media item.

## Baidu Baike / 百度百科

Tellus prefers the configured official Baidu Baike API. Public-page parsing is an **experimental opt-in fallback**, disabled by default. It is not a guaranteed source because site terms, robots policy, anti-bot pages and HTML structure can change.

Authoritative reference:

- Baidu AI/百科 API documentation: https://cloud.baidu.com/doc/qianfan-api/s/Cmocj7w03

Release action: keep the public-page fallback off by default; review current terms/robots behavior before enabling it in a distribution. Captcha/safety-verification pages must fail closed.

## YouTube

Tellus does not scrape YouTube pages and does not download/re-host streams. If the player supplies an API key, Tellus uses **YouTube Data API v3 search metadata** and opens the source page for playback. Without a key it may create an external search URL only.

Authoritative references:

- API getting started: https://developers.google.com/youtube/v3/getting-started
- API Services Terms: https://developers.google.com/youtube/terms/api-services-terms-of-service
- Developer Policies: https://developers.google.com/youtube/terms/developer-policies

Release action: re-check required minimum functionality, branding, privacy disclosures, storage/refresh obligations and API-key restrictions. Do not cache or derive prohibited data beyond the applicable policy.

## Bilibili / 哔哩哔哩

Tellus does **not** ship a Bilibili crawler. Mainland-China video fallback only generates an external Bilibili search link. It does not copy page text, comments, thumbnails or video streams into the mod without a provider/API path that expressly permits the use.

Authoritative reference:

- Bilibili Open Platform / developer agreements: https://openhome.bilibili.com/

Release action: if an official API integration is added later, review the then-current platform agreement and required authorization before enabling it. Do not convert the link-only fallback into page scraping without that review.


## Video playback surface

TM52.1 does not ship a local video importer or bundled FFmpeg backend. Encyclopedia video items stay tied to their provider metadata and source URL. An in-game play marker is used only when a compatible `TellusVideoBackend` is present for that concrete media item; otherwise the UI uses the source page where appropriate.

External platforms such as YouTube and Bilibili remain subject to their own integration terms. Tellus keeps those paths on official API/metadata or source links and does not introduce a stream downloader in TM52.1. Re-check the current provider terms before release.

## Optional neutral-topic media filter

The optional video-topic filter is a best-effort product preference, not a content-classification guarantee. It does not modify place names or encyclopedia text. External sites can change after Tellus creates a link.

Release action: describe this as **best-effort** only. Never promise that third-party pages are free of sensitive material.

## Release checks

Before a public release:

1. Run `./gradlew buildMatrix`.
2. Test the exact release JAR on all supported loader and Minecraft versions.
3. Re-check every provider policy linked above for material changes.
4. Verify map attribution is continuously visible and accurate for the selected tile source.
5. Verify no API keys/tokens are bundled in resources, examples, logs or screenshots.
6. Verify experimental direct HTML fallback remains disabled by default unless the target site has been re-reviewed for the release; the UI may expose it, but it must fail closed on access/verification restrictions.
7. Verify YouTube/Bilibili paths remain metadata/API or external-link only; no stream downloader or hidden crawler has been introduced.
8. Verify third-party photo/video source, author and license metadata are retained when available.

## Geoapify

Tellus can use Geoapify as an **optional keyed reverse-geocoding source**. It is not bundled with a shared key. The request language follows the current Minecraft language where the provider supports that language.

Geoapify currently requires an API key for Geocoding API access. Its free plan is provider-controlled and may change. At the time of the TM51 review, the Geocoding documentation described a free key without a credit card and up to 3,000 geocoding requests/day. Geoapify's terms require OpenStreetMap attribution for use of the service and additionally require Geoapify attribution on the Free subscription.

Authoritative references:

- Geocoding API: https://apidocs.geoapify.com/docs/geocoding/
- Terms and attribution: https://www.geoapify.com/terms-and-conditions/

Release action: keep required attribution visible, do not split traffic across accounts/projects to bypass limits, and re-check the current free-plan quota/terms before release.

## TM51 localization and regional depth

Reverse-geocoding providers are asked for the current Minecraft language when their APIs support it. Tellus no longer rewrites regional display names in the client. Provider-localized names are preserved after ordinary one-line UI sanitisation.

For supported regional providers, parsers keep a stable county/district-like administrative tier when available. Otherwise, Tellus keeps the deepest reliable returned level instead of inventing or machine-translating a place name.
