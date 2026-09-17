package com.yucareux.tellusminimap.client.map;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Built-in raster map sources.
 *
 * <p>Selection is intentionally manual. Regional providers live here so players can choose the
 * map ecosystem they want; the client does not inspect real-world location, IP country, or the
 * currently viewed Tellus country to switch providers automatically.</p>
 */
public final class MapTileProviders {
   public static final MapTileProvider OSM_STANDARD = new MapTileProvider(
      "osm_standard",
      "Global Street (OSM)",
      "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
      "© OpenStreetMap contributors",
      3, 19, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider OPEN_TOPO_TERRAIN = new MapTileProvider(
      "opentopomap_terrain",
      "Global Terrain",
      "https://a.tile.opentopomap.org/{z}/{x}/{y}.png",
      "© OpenStreetMap contributors | OpenTopoMap",
      3, 17, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider ESRI_WORLD_IMAGERY = new MapTileProvider(
      "esri_world_imagery",
      "Global Satellite (Esri)",
      "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
      "Powered by Esri",
      3, 19, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );

   public static final MapTileProvider AMAP_STREET = new MapTileProvider(
      "amap_street",
      "CN AMap Street",
      "https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=7&x={x}&y={y}&z={z}",
      "© AMap",
      3, 18, CoordinateSystem.GCJ02_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider AMAP_SATELLITE = new MapTileProvider(
      "amap_satellite_v2",
      "CN AMap Satellite",
      "https://wprd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scl=1&style=6&x={x}&y={y}&z={z}",
      "© AMap",
      3, 18, CoordinateSystem.GCJ02_WEB_MERCATOR, false, ""
   );

   public static final MapTileProvider GSI_JAPAN_STANDARD = new MapTileProvider(
      "gsi_japan_standard",
      "JP GSI Standard",
      "https://cyberjapandata.gsi.go.jp/xyz/std/{z}/{x}/{y}.png",
      "© GSI Japan",
      2, 18, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider USGS_TOPO = new MapTileProvider(
      "usgs_topo",
      "US USGS Topo",
      "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/{z}/{y}/{x}",
      "USGS The National Map",
      0, 23, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider NRCAN_CBMT = new MapTileProvider(
      "nrcan_cbmt",
      "CA NRCan CBMT",
      "https://maps-cartes.services.geo.ca/server2_serveur2/rest/services/BaseMaps/CBMT_CBCT_GEOM_3857/MapServer/tile/{z}/{y}/{x}",
      "https://maps-cartes.services.geo.ca/server2_serveur2/rest/services/BaseMaps/CBMT_TXT_3857/MapServer/tile/{z}/{y}/{x}",
      "© Natural Resources Canada",
      0, 23, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider BASEMAP_DE = new MapTileProvider(
      "basemap_de",
      "DE basemap.de",
      "https://sgx.geodatenzentrum.de/wmts_basemapde/tile/1.0.0/de_basemapde_web_raster_farbe/default/GLOBAL_WEBMERCATOR/{z}/{y}/{x}.png",
      "© GeoBasis-DE / BKG",
      0, 18, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider IGN_FRANCE_PLAN = new MapTileProvider(
      "ign_france_plan",
      "FR IGN Plan",
      "https://data.geopf.fr/wmts?SERVICE=WMTS&VERSION=1.0.0&REQUEST=GetTile&STYLE=normal&TILEMATRIXSET=PM&FORMAT=image/png&LAYER=GEOGRAPHICALGRIDSYSTEMS.PLANIGNV2&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}",
      "© IGN France",
      0, 18, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider OS_UK_ROAD = new MapTileProvider(
      "os_uk_road",
      "GB Ordnance Survey Road",
      "https://api.os.uk/maps/raster/v1/zxy/Road_3857/{z}/{x}/{y}.png?key={key}",
      "© Ordnance Survey",
      7, 20, CoordinateSystem.WGS84_WEB_MERCATOR, true, "tellusminimap.map.osApiKey"
   );
   public static final MapTileProvider SWISSTOPO = new MapTileProvider(
      "swisstopo_pixelkarte",
      "CH swisstopo",
      "https://wmts.geo.admin.ch/1.0.0/ch.swisstopo.pixelkarte-farbe/default/current/3857/{z}/{x}/{y}.jpeg",
      "© swisstopo",
      0, 18, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider KARTVERKET_TOPO = new MapTileProvider(
      "kartverket_topo",
      "NO Kartverket Topo",
      "https://cache.kartverket.no/v1/wmts/1.0.0/topo/default/webmercator/{z}/{y}/{x}.png",
      "© Kartverket",
      0, 18, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider GUGIK_POLAND_BDOT = new MapTileProvider(
      "gugik_poland_bdot",
      "PL GUGiK Topographic",
      "https://integracja.gugik.gov.pl/cgi-bin/KrajowaIntegracjaBazDanychObiektowTopograficznych?language=pol&FORMAT=image/png&TRANSPARENT=FALSE&VERSION=1.3.0&SERVICE=WMS&REQUEST=GetMap&LAYERS=bdot&STYLES=&CRS=EPSG:3857&WIDTH=256&HEIGHT=256&BBOX={bbox3857}",
      "© GUGiK / Geoportal.gov.pl",
      16, 20, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider GEOSCIENCE_AUSTRALIA = new MapTileProvider(
      "ga_national_basemap",
      "AU Geoscience Australia",
      "https://services.ga.gov.au/gis/rest/services/NationalBaseMap/MapServer/tile/{z}/{y}/{x}",
      "© Geoscience Australia / OSM",
      0, 23, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider ARGENTINA_ARGENMAP = new MapTileProvider(
      "argentina_argenmap",
      "AR IGN Argenmap",
      "https://wms.ign.gob.ar/geoserver/gwc/service/tms/1.0.0/capabaseargenmap@EPSG%3A3857@png/{z}/{x}/{-y}.png",
      "© IGN Argentina / OSM",
      3, 18, CoordinateSystem.WGS84_WEB_MERCATOR, false, ""
   );
   public static final MapTileProvider INDIA_BHUVAN_MAPPLS = new MapTileProvider(
      "india_bhuvan_mappls",
      "IN Bhuvan Imagery (Mappls)",
      "https://apis.mappls.com/advancedmaps/v1/{key}/bhuvan_imagery/{z}/{x}/{y}.png",
      "Mappls / Bhuvan imagery",
      3, 18, CoordinateSystem.WGS84_WEB_MERCATOR, true, "tellusminimap.map.mapplsApiKey"
   );

   public static final MapTileProvider YANDEX_MAP = new MapTileProvider(
      "yandex_map",
      "Yandex Raster",
      "https://tiles.api-maps.yandex.ru/v1/tiles/?x={x}&y={y}&z={z}&lang=en_US&l=map&projection=web_mercator&apikey={key}",
      "© Yandex",
      0, 21, CoordinateSystem.WGS84_WEB_MERCATOR, true, "tellusminimap.map.yandexApiKey"
   );
   public static final MapTileProvider TWOGIS_MAP = new MapTileProvider(
      "2gis_map",
      "2GIS Raster",
      "https://tile{s}.maps.2gis.com/v2/tiles/online_sd/{z}/{x}/{y}.png?key={key}",
      "© 2GIS",
      0, 20, CoordinateSystem.WGS84_WEB_MERCATOR, true, "tellusminimap.map.2gisApiKey"
   );
   public static final MapTileProvider HERE_GLOBAL = new MapTileProvider(
      "here_global",
      "HERE Global",
      "https://maps.hereapi.com/v3/base/mc/{z}/{x}/{y}/png?style=explore.day&apiKey={key}",
      "© HERE",
      0, 20, CoordinateSystem.WGS84_WEB_MERCATOR, true, "tellusminimap.map.hereApiKey"
   );
   public static final MapTileProvider TOMTOM_GLOBAL = new MapTileProvider(
      "tomtom_global",
      "TomTom Global",
      "https://api.tomtom.com/map/1/tile/basic/main/{z}/{x}/{y}.png?key={key}",
      "© TomTom",
      0, 22, CoordinateSystem.WGS84_WEB_MERCATOR, true, "tellusminimap.map.tomtomApiKey"
   );

   public static final MapTileProvider DEFAULT = OSM_STANDARD;
   private static final List<MapTileProvider> SELECTABLE = List.of(
      OSM_STANDARD,
      OPEN_TOPO_TERRAIN,
      ESRI_WORLD_IMAGERY,
      AMAP_STREET,
      AMAP_SATELLITE,
      GSI_JAPAN_STANDARD,
      USGS_TOPO,
      NRCAN_CBMT,
      BASEMAP_DE,
      IGN_FRANCE_PLAN,
      OS_UK_ROAD,
      SWISSTOPO,
      KARTVERKET_TOPO,
      GUGIK_POLAND_BDOT,
      GEOSCIENCE_AUSTRALIA,
      ARGENTINA_ARGENMAP,
      INDIA_BHUVAN_MAPPLS,
      YANDEX_MAP,
      TWOGIS_MAP,
      HERE_GLOBAL,
      TOMTOM_GLOBAL
   );
   private static final Map<String, MapTileProvider> PROVIDERS = createProviders();

   private MapTileProviders() {
   }

   public static Collection<MapTileProvider> all() {
      return PROVIDERS.values();
   }

   /** Only expose sources that can actually be requested with the current key configuration. */
   public static List<MapTileProvider> selectable() {
      return SELECTABLE.stream().filter(MapTileProvider::configured).toList();
   }

   public static Optional<MapTileProvider> byId(String id) {
      return Optional.ofNullable(PROVIDERS.get(id));
   }

   public static MapTileProvider byIdOrDefault(String id) {
      return byId(id).filter(MapTileProvider::configured).orElse(DEFAULT);
   }

   private static Map<String, MapTileProvider> createProviders() {
      Map<String, MapTileProvider> providers = new LinkedHashMap<>();
      for (MapTileProvider provider : SELECTABLE) {
         register(providers, provider);
      }
      return Collections.unmodifiableMap(providers);
   }

   private static void register(Map<String, MapTileProvider> providers, MapTileProvider provider) {
      Objects.requireNonNull(provider, "provider");
      MapTileProvider previous = providers.putIfAbsent(provider.id(), provider);
      if (previous != null) {
         throw new IllegalStateException("Duplicate map tile provider id: " + provider.id());
      }
   }
}
