package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

final class AtlasGatewayMediaProvider implements GeoMediaProvider {
   private static final int MAX_JSON = 2 * 1024 * 1024;
   private final boolean regional;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor;

   AtlasGatewayMediaProvider(boolean regional) {
      this.regional = regional;
      this.executor = DataAsyncScheduler.serialInteractive(regional ? "atlas-regional-media" : "atlas-global-media");
   }

   @Override
   public CompletableFuture<GeoMediaSet> find(double latitude, double longitude, String language, GeoArticle article, boolean includeVideo) {
      String endpoint = this.regional
         ? ClientConfig.configuredAtlasRegionalEndpoint()
         : ClientConfig.configuredAtlasGlobalEndpoint();
      if (endpoint.isBlank()) return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      long generation = this.requests.generation();
      try {
      return CompletableFuture.supplyAsync(() -> {
         if (!this.requests.isCurrent(generation)) return GeoMediaSet.EMPTY;
         try {
            String query = "lat=" + latitude + "&lon=" + longitude
               + "&lang=" + URLEncoder.encode(Objects.requireNonNullElse(language, "en"), StandardCharsets.UTF_8)
               + "&videos=" + (includeVideo ? "1" : "0")
               + (article == null || article.title().isBlank() ? "" : "&title=" + URLEncoder.encode(article.title(), StandardCharsets.UTF_8));
            JsonObject root = readJson(endpoint.replaceAll("/+$", "") + "/media/nearby?" + query, generation);
            return parse(root);
         } catch (Exception error) {
            TellusMinimap.LOGGER.debug("Atlas media gateway unavailable: {}", error.getMessage());
            return GeoMediaSet.EMPTY;
         }
      }, this.executor);
      } catch (RejectedExecutionException rejected) {
         TellusMinimap.LOGGER.debug("{} media queue is full; skipping this request", this.getClass().getSimpleName());
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
   }

   private JsonObject readJson(String url, long generation) throws IOException {
      URI uri = URI.create(url);
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, generation, 2500, 6000, MAX_JSON,
         "TellusMinimap/0.0.1 (geographic media)", AtlasGatewayAuth.headers(uri, Map.of("Accept", "application/json"))
      );
      if (response.status() == 404) return new JsonObject();
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      JsonElement parsed = JsonParser.parseString(response.utf8());
      return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
   }

   private static GeoMediaSet parse(JsonObject root) {
      List<GeoPhoto> photos = new ArrayList<>();
      JsonArray photoArray = array(root, "photos");
      if (photoArray != null) for (JsonElement element : photoArray) {
         if (!element.isJsonObject()) continue;
         JsonObject p = element.getAsJsonObject();
         List<String> urls = strings(p, "urls");
         if (urls.isEmpty()) {
            String url = string(p, "url");
            if (!url.isBlank()) urls = List.of(url);
         }
         if (urls.isEmpty()) continue;
         photos.add(new GeoPhoto(
            string(p, "id"), string(p, "caption"), string(p, "author"), string(p, "license"),
            defaultString(string(p, "source_name"), "Tellus Atlas"), string(p, "source_url"),
            number(p, "latitude", Double.NaN), number(p, "longitude", Double.NaN),
            number(p, "distance_m", Double.POSITIVE_INFINITY), number(p, "confidence", 0.7), urls
         ));
      }

      List<GeoVideo> videos = new ArrayList<>();
      JsonArray videoArray = array(root, "videos");
      if (videoArray != null) for (JsonElement element : videoArray) {
         if (!element.isJsonObject()) continue;
         JsonObject v = element.getAsJsonObject();
         String stream = string(v, "stream_url");
         if (stream.isBlank()) continue;
         List<GeoVideo.SubtitleTrack> tracks = new ArrayList<>();
         JsonArray subtitleArray = array(v, "subtitles");
         if (subtitleArray != null) for (JsonElement subtitle : subtitleArray) {
            if (!subtitle.isJsonObject()) continue;
            JsonObject s = subtitle.getAsJsonObject();
            tracks.add(new GeoVideo.SubtitleTrack(string(s, "language"), string(s, "label"), string(s, "url"), bool(s, "translated")));
         }
         videos.add(new GeoVideo(
            string(v, "id"), string(v, "title"), defaultString(string(v, "source_name"), "Tellus Atlas"),
            string(v, "source_url"), stream, string(v, "language"), (long)number(v, "duration_ms", 0),
            strings(v, "thumbnail_urls"), tracks
         ));
      }
      return new GeoMediaSet(photos, videos);
   }

   private static JsonArray array(JsonObject root, String key) {
      JsonElement value = root == null ? null : root.get(key);
      return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
   }
   private static List<String> strings(JsonObject root, String key) {
      JsonArray values = array(root, key);
      if (values == null) return List.of();
      List<String> out = new ArrayList<>();
      for (JsonElement value : values) if (value.isJsonPrimitive()) {
         String text = value.getAsString().trim(); if (!text.isBlank()) out.add(text);
      }
      return out;
   }
   private static String string(JsonObject root, String key) {
      try { JsonElement value = root.get(key); return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : ""; }
      catch (RuntimeException ignored) { return ""; }
   }
   private static double number(JsonObject root, String key, double fallback) {
      try { JsonElement value = root.get(key); return value != null && value.isJsonPrimitive() ? value.getAsDouble() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }
   private static boolean bool(JsonObject root, String key) {
      try { JsonElement value = root.get(key); return value != null && value.isJsonPrimitive() && value.getAsBoolean(); }
      catch (RuntimeException ignored) { return false; }
   }
   private static String defaultString(String value, String fallback) { return value == null || value.isBlank() ? fallback : value; }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }
}
