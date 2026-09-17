package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/**
 * Optional mainland-China scenic-photo provider backed by Baidu Maps Place Web Service.
 *
 * <p>This provider is deliberately opt-in because the Place photo field depends on the caller's
 * Baidu Maps account/permissions. No web-page scraping is performed. It is a second regional
 * source after AMap so a blocked overseas image host does not leave both the map card and the full
 * encyclopedia without pictures.</p>
 */
final class BaiduMapMediaProvider implements GeoMediaProvider {
   private static final int MAX_JSON = 2 * 1024 * 1024;
   private static final double EARTH_RADIUS = 6371008.8;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor = DataAsyncScheduler.serialInteractive("baidu-map-media");

   @Override
   public CompletableFuture<GeoMediaSet> find(
      double latitude, double longitude, String language, GeoArticle article, boolean includeVideo
   ) {
      String ak = ClientConfig.configuredBaiduMapAk();
      if (ak.isBlank() || !CoordinateAdapters.isInsideChina(latitude, longitude)) {
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
      long generation = this.requests.generation();
      try {
      return CompletableFuture.supplyAsync(() -> {
         if (!this.requests.isCurrent(generation)) return GeoMediaSet.EMPTY;
         try {
            return new GeoMediaSet(this.lookup(latitude, longitude, article, ak, generation), List.of());
         } catch (Exception error) {
            TellusMinimap.LOGGER.debug("Baidu Maps media lookup failed: {}", error.getMessage());
            return GeoMediaSet.EMPTY;
         }
      }, this.executor);
      } catch (RejectedExecutionException rejected) {
         TellusMinimap.LOGGER.debug("{} media queue is full; skipping this request", this.getClass().getSimpleName());
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
   }

   private List<GeoPhoto> lookup(double lat, double lon, GeoArticle article, String ak, long generation) throws IOException {
      SlippyMapPoint bd = CoordinateAdapters.toBd09(lat, lon);
      String title = article == null ? "" : article.title().trim();
      String query = !title.isBlank() && title.length() <= 80 ? title : "旅游景点";
      String url = "https://api.map.baidu.com/place/v2/search"
         + "?query=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
         + "&location=" + String.format(Locale.ROOT, "%.6f,%.6f", bd.getLatitude(), bd.getLongitude())
         + "&radius=20000&output=json&scope=2&photo_show=true&page_size=10&page_num=0"
         + "&ak=" + URLEncoder.encode(ak, StandardCharsets.UTF_8);

      JsonObject root = this.readJson(url, generation);
      if (integer(root, "status", -1) != 0) return List.of();
      JsonArray results = array(root, "results");
      if (results == null) return List.of();

      List<GeoPhoto> photos = new ArrayList<>();
      for (JsonElement element : results) {
         if (!element.isJsonObject()) continue;
         JsonObject poi = element.getAsJsonObject();
         String name = string(poi, "name");
         String uid = string(poi, "uid");
         JsonObject location = object(poi, "location");
         double bdLat = number(location, "lat", Double.NaN);
         double bdLon = number(location, "lng", Double.NaN);
         double wgsLat = Double.NaN, wgsLon = Double.NaN;
         if (Double.isFinite(bdLat) && Double.isFinite(bdLon)) {
            SlippyMapPoint wgs = CoordinateAdapters.fromBd09(bdLat, bdLon);
            wgsLat = wgs.getLatitude();
            wgsLon = wgs.getLongitude();
         }
         double distance = Double.isFinite(wgsLat) && Double.isFinite(wgsLon)
            ? haversine(lat, lon, wgsLat, wgsLon) : Double.POSITIVE_INFINITY;
         if (distance > 25000.0) continue;

         JsonObject detail = object(poi, "detail_info");
         String tag = detail == null ? "" : firstNonBlank(string(detail, "tag"), string(detail, "type"));
         JsonArray photoArray = array(poi, "photos");
         if (photoArray == null && detail != null) photoArray = array(detail, "photos");
         if (photoArray == null) continue;

         int ordinal = 0;
         for (JsonElement photoElement : photoArray) {
            String imageUrl = "";
            String caption = name;
            if (photoElement.isJsonPrimitive()) {
               imageUrl = photoElement.getAsString().trim();
            } else if (photoElement.isJsonObject()) {
               JsonObject photo = photoElement.getAsJsonObject();
               imageUrl = firstNonBlank(string(photo, "url"), string(photo, "image"), string(photo, "photo_url"));
               caption = firstNonBlank(string(photo, "title"), string(photo, "description"), name);
            }
            if (!isHttp(imageUrl)) continue;
            double confidence = confidence(distance, title, name, tag);
            photos.add(new GeoPhoto(
               "baidu-map:" + (uid.isBlank() ? name : uid) + ":" + ordinal++,
               caption, "", "", "Baidu Maps", "", wgsLat, wgsLon, distance, confidence,
               List.of(imageUrl)
            ));
            if (photos.size() >= 10) return photos;
         }
      }
      return photos;
   }

   private JsonObject readJson(String url, long generation) throws IOException {
      DataHttpTransport.Response response = DataHttpTransport.get(
         URI.create(url), this.requests, generation, 2800, 5500, MAX_JSON,
         "TellusMinimap/0.0.1 (Baidu Maps POI media)", Map.of("Accept", "application/json")
      );
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      JsonElement parsed = JsonParser.parseString(response.utf8());
      return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
   }

   private static double confidence(double distance, String targetTitle, String poiName, String tag) {
      double score = 0.61;
      if (Double.isFinite(distance)) score += Math.max(0.0, 0.22 * (1.0 - Math.min(1.0, distance / 20000.0)));
      if (!targetTitle.isBlank() && !poiName.isBlank()) {
         String a = normalize(targetTitle), b = normalize(poiName);
         if (a.equals(b)) score += 0.14;
         else if (a.contains(b) || b.contains(a)) score += 0.09;
      }
      String type = tag == null ? "" : tag;
      if (type.contains("景") || type.contains("公园") || type.contains("自然") || type.contains("山") || type.contains("湖")) score += 0.07;
      return Math.max(0.0, Math.min(0.97, score));
   }

   private static String normalize(String value) {
      return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[\\s·・_-]+", "");
   }
   private static boolean isHttp(String value) {
      try {
         String scheme = URI.create(value).getScheme();
         return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
      } catch (RuntimeException ignored) { return false; }
   }
   private static JsonObject object(JsonObject root, String key) {
      JsonElement value = root == null ? null : root.get(key);
      return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
   }
   private static JsonArray array(JsonObject root, String key) {
      JsonElement value = root == null ? null : root.get(key);
      return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
   }
   private static String string(JsonObject root, String key) {
      try {
         JsonElement value = root == null ? null : root.get(key);
         return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : "";
      } catch (RuntimeException ignored) { return ""; }
   }
   private static double number(JsonObject root, String key, double fallback) {
      try {
         JsonElement value = root == null ? null : root.get(key);
         return value != null && value.isJsonPrimitive() ? value.getAsDouble() : fallback;
      } catch (RuntimeException ignored) { return fallback; }
   }
   private static int integer(JsonObject root, String key, int fallback) {
      try { return (int)Math.round(number(root, key, fallback)); }
      catch (RuntimeException ignored) { return fallback; }
   }
   private static String firstNonBlank(String... values) {
      if (values != null) for (String value : values) if (value != null && !value.isBlank()) return value;
      return "";
   }
   private static double haversine(double lat1, double lon1, double lat2, double lon2) {
      double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
      double dp = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
      double h = Math.sin(dp / 2.0) * Math.sin(dp / 2.0)
         + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2.0) * Math.sin(dl / 2.0);
      return EARTH_RADIUS * 2.0 * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0.0, 1.0 - h)));
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }
}
