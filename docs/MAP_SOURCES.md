# Map sources

Map-source selection is manual. The client does not use the player's real-world location, IP country, GPS/OS location, or the currently viewed Tellus country to switch providers automatically.

## Built-in sources

| ID | UI name | Intended coverage | Key-backed |
|---|---|---|---|
| `osm_standard` | Global Street (OSM) | Global | No |
| `opentopomap_terrain` | Global Terrain | Global | No |
| `esri_world_imagery` | Global Satellite (Esri) | Global | No |
| `amap_street` | CN AMap Street | China-oriented | No |
| `amap_satellite_v2` | CN AMap Satellite | China-oriented | No |
| `gsi_japan_standard` | JP GSI Standard | Japan | No |
| `usgs_topo` | US USGS Topo | United States | No |
| `nrcan_cbmt` | CA NRCan CBMT | Canada | No |
| `basemap_de` | DE basemap.de | Germany | No |
| `ign_france_plan` | FR IGN Plan | France | No |
| `os_uk_road` | GB Ordnance Survey Road | Great Britain | Yes |
| `swisstopo_pixelkarte` | CH swisstopo | Switzerland | No |
| `kartverket_topo` | NO Kartverket Topo | Norway | No |
| `gugik_poland_bdot` | PL GUGiK Topographic | Poland | No |
| `ga_national_basemap` | AU Geoscience Australia | Australia and territories | No |
| `argentina_argenmap` | AR IGN Argenmap | Argentina | No |
| `india_bhuvan_mappls` | IN Bhuvan Imagery (Mappls) | India imagery | Yes |
| `yandex_map` | Yandex Raster | Yandex Tiles API coverage | Yes |
| `2gis_map` | 2GIS Raster | 2GIS Raster Tiles coverage | Yes |
| `here_global` | HERE Global | Global | Yes |
| `tomtom_global` | TomTom Global | Global | Yes |

## Credentials

Key-backed providers use these JVM property names:

```text
tellusminimap.map.osApiKey
tellusminimap.map.mapplsApiKey
tellusminimap.map.yandexApiKey
tellusminimap.map.2gisApiKey
tellusminimap.map.hereApiKey
tellusminimap.map.tomtomApiKey
```

The client can also store local provider keys in `config/tellus-minimap-credentials.json`. A matching JVM system property overrides the local value.

Example:

```text
-Dtellusminimap.map.hereApiKey=YOUR_KEY
-Dtellusminimap.map.tomtomApiKey=YOUR_KEY
```

Map services remain subject to each provider's current terms, attribution requirements, quotas, and coverage. The map UI should preserve provider attribution.

### Nominatim endpoint override

Forward and reverse Nominatim requests use `https://nominatim.openstreetmap.org` by default.
Operators who run their own compatible service can replace the base endpoint with the JVM property
`-Dtellusminimap.nominatim.endpoint=https://nominatim.example.net`. The value must be an HTTP(S)
base URL with a host and without embedded credentials, query parameters, or fragments.
