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

/** Uses AMap's official POI photo field as a reachable regional photo source for mainland China. */
final class AMapMediaProvider implements GeoMediaProvider {
   private static final int MAX_JSON = 2 * 1024 * 1024;
   private static final double EARTH_RADIUS = 6371008.8;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor = DataAsyncScheduler.serialInteractive("amap-media");

   @Override
   public CompletableFuture<GeoMediaSet> find(double latitude, double longitude, String language, GeoArticle article, boolean includeVideo) {
      String key = ClientConfig.configuredAMapWebKey();
      if (key.isBlank() || !CoordinateAdapters.isInsideChina(latitude, longitude)) {
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
      long generation = this.requests.generation();
      try {
      return CompletableFuture.supplyAsync(() -> {
         if (!this.requests.isCurrent(generation)) return GeoMediaSet.EMPTY;
         try { return new GeoMediaSet(this.lookup(latitude, longitude, article, key, generation), List.of()); }
         catch (Exception error) {
            TellusMinimap.LOGGER.debug("AMap media lookup failed: {}", error.getMessage());
            return GeoMediaSet.EMPTY;
         }
      }, this.executor);
      } catch (RejectedExecutionException rejected) {
         TellusMinimap.LOGGER.debug("{} media queue is full; skipping this request", this.getClass().getSimpleName());
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
   }

   private List<GeoPhoto> lookup(double lat, double lon, GeoArticle article, String key, long generation) throws IOException {
      SlippyMapPoint gcj = CoordinateAdapters.toGcj02(lat, lon);
      StringBuilder url = new StringBuilder("https://restapi.amap.com/v5/place/around?key=")
         .append(URLEncoder.encode(key, StandardCharsets.UTF_8))
         .append("&location=").append(String.format(Locale.ROOT, "%.6f,%.6f", gcj.getLongitude(), gcj.getLatitude()))
         .append("&radius=15000&sortrule=distance&page_size=12&page_num=1&show_fields=photos");
      String title = article == null ? "" : article.title().trim();
      if (!title.isBlank() && title.length() <= 80) {
         url.append("&keywords=").append(URLEncoder.encode(title, StandardCharsets.UTF_8));
      } else {
         // 110000 is the broad scenic-site class. Without this, AMap defaults to restaurants,
         // residential POIs and local services, which are poor candidates for a landscape card.
         url.append("&types=110000");
      }

      JsonObject root = readJson(url.toString(), generation);
      if (!"1".equals(string(root, "status"))) return List.of();
      JsonArray pois = array(root, "pois");
      if (pois == null) return List.of();
      List<GeoPhoto> photos = new ArrayList<>();
      for (JsonElement element : pois) {
         if (!element.isJsonObject()) continue;
         JsonObject poi = element.getAsJsonObject();
         double distance = parseDouble(string(poi, "distance"), Double.POSITIVE_INFINITY);
         if (distance > 20000.0) continue;
         double[] poiWgs = parseWgsLocation(string(poi, "location"));
         if (Double.isFinite(poiWgs[0]) && Double.isFinite(poiWgs[1])) {
            distance = haversine(lat, lon, poiWgs[0], poiWgs[1]);
         }
         String name = string(poi, "name");
         String type = string(poi, "type");
         JsonArray items = array(poi, "photos");
         if (items == null) continue;
         int ordinal = 0;
         for (JsonElement photoElement : items) {
            if (!photoElement.isJsonObject()) continue;
            JsonObject photo = photoElement.getAsJsonObject();
            String imageUrl = string(photo, "url");
            if (imageUrl.isBlank() || !isHttp(imageUrl)) continue;
            String caption = string(photo, "title");
            if (caption.isBlank()) caption = name;
            double confidence = confidence(distance, title, name, type);
            photos.add(new GeoPhoto(
               "amap:" + string(poi, "id") + ":" + ordinal++, caption, "", "",
               "AMap", "", poiWgs[0], poiWgs[1], distance, confidence, List.of(imageUrl)
            ));
            if (photos.size() >= 10) return photos;
         }
      }
      return photos;
   }

   private JsonObject readJson(String url, long generation) throws IOException {
      DataHttpTransport.Response response = DataHttpTransport.get(
         URI.create(url), this.requests, generation, 2500, 5000, MAX_JSON,
         "TellusMinimap/0.0.1 (AMap POI media)", Map.of("Accept", "application/json")
      );
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      JsonElement parsed = JsonParser.parseString(response.utf8());
      return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
   }

   private static double[] parseWgsLocation(String location) {
      try {
         String[] parts = location.split(",", 2);
         double gcjLon = Double.parseDouble(parts[0]);
         double gcjLat = Double.parseDouble(parts[1]);
         SlippyMapPoint wgs = CoordinateAdapters.fromGcj02(gcjLat, gcjLon);
         return new double[]{wgs.getLatitude(), wgs.getLongitude()};
      } catch (RuntimeException ignored) { return new double[]{Double.NaN, Double.NaN}; }
   }

   private static double confidence(double distance, String targetTitle, String poiName, String type) {
      double score = 0.62;
      if (Double.isFinite(distance)) score += Math.max(0.0, 0.22 * (1.0 - Math.min(1.0, distance / 15000.0)));
      if (!targetTitle.isBlank() && !poiName.isBlank()) {
         String a = normalize(targetTitle), b = normalize(poiName);
         if (a.equals(b)) score += 0.14;
         else if (a.contains(b) || b.contains(a)) score += 0.09;
      }
      if (type.contains("风景") || type.contains("景点") || type.contains("公园") || type.contains("自然")) score += 0.07;
      return Math.max(0.0, Math.min(0.98, score));
   }

   private static String normalize(String value) { return value.toLowerCase(Locale.ROOT).replaceAll("[\\s·・_-]+", ""); }
   private static boolean isHttp(String value) {
      try { String scheme = URI.create(value).getScheme(); return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme); }
      catch (RuntimeException ignored) { return false; }
   }
   private static JsonArray array(JsonObject root, String key) {
      JsonElement value = root == null ? null : root.get(key); return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
   }
   private static String string(JsonObject root, String key) {
      try { JsonElement value = root.get(key); return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : ""; }
      catch (RuntimeException ignored) { return ""; }
   }
   private static double parseDouble(String value, double fallback) { try { return Double.parseDouble(value); } catch (RuntimeException ignored) { return fallback; } }
   private static double haversine(double lat1, double lon1, double lat2, double lon2) {
      double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dp = Math.toRadians(lat2-lat1), dl = Math.toRadians(lon2-lon1);
      double h = Math.sin(dp/2)*Math.sin(dp/2) + Math.cos(p1)*Math.cos(p2)*Math.sin(dl/2)*Math.sin(dl/2);
      return EARTH_RADIUS * 2.0 * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0.0, 1.0-h)));
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }
}
