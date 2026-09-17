package com.yucareux.tellusminimap.client.atlas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** YouTube Data API v3 metadata discovery. It never scrapes pages or downloads video bytes. */
final class YouTubeVideoProvider implements GeoMediaProvider {
   private static final int MAX_BYTES = 1024 * 1024;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final Executor executor = DataAsyncScheduler.serialInteractive("youtube-video-search");

   @Override
   public CompletableFuture<GeoMediaSet> find(double latitude, double longitude, String language, GeoArticle article, boolean includeVideo) {
      if (!includeVideo || article == null || article.title().isBlank() || !MediaContentSafety.neutralTopic(article)) {
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
      String key = ClientConfig.configuredYouTubeApiKey().trim();
      if (key.isBlank()) return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      long token = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> this.query(article.title(), language, key, token), this.executor)
            .exceptionally(error -> GeoMediaSet.EMPTY);
      } catch (RejectedExecutionException busy) {
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
   }

   private GeoMediaSet query(String title, String language, String key, long token) {
      try {
         String lang = baseLanguage(language);
         String url = "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&maxResults=4"
            + "&safeSearch=strict&videoEmbeddable=true&videoSyndicated=true"
            + "&relevanceLanguage=" + enc(lang) + "&q=" + enc(title + " travel geography") + "&key=" + enc(key);
         DataHttpTransport.Response response = DataHttpTransport.get(URI.create(url), this.requests, token,
            3000, 5000, MAX_BYTES, "TellusMinimap/0.0.1 (YouTube Data API)", Map.of("Accept", "application/json"));
         if (response.status() != 200) return GeoMediaSet.EMPTY;
         JsonObject root = JsonParser.parseString(response.utf8()).getAsJsonObject();
         JsonArray items = root.has("items") && root.get("items").isJsonArray() ? root.getAsJsonArray("items") : new JsonArray();
         List<GeoVideo> videos = new ArrayList<>();
         for (JsonElement element : items) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            JsonObject id = obj(item, "id"), snippet = obj(item, "snippet");
            String videoId = str(id, "videoId"), videoTitle = str(snippet, "title");
            if (videoId.isBlank() || videoTitle.isBlank()) continue;
            List<String> thumbs = new ArrayList<>();
            JsonObject thumbnails = obj(snippet, "thumbnails");
            for (String size : new String[]{"maxres", "high", "medium", "default"}) {
               JsonObject thumb = obj(thumbnails, size);
               String u = str(thumb, "url");
               if (!u.isBlank() && !thumbs.contains(u)) thumbs.add(u);
            }
            GeoVideo video = new GeoVideo("youtube:" + videoId, videoTitle, "YouTube",
               "https://www.youtube.com/watch?v=" + videoId, "", lang, 0L, thumbs, List.of());
            if (!MediaContentSafety.filterVideos(new GeoMediaSet(List.of(), List.of(video)), null).videos().isEmpty()) videos.add(video);
         }
         return MediaContentSafety.filterVideos(new GeoMediaSet(List.of(), videos), null);
      } catch (Exception ignored) {
         return GeoMediaSet.EMPTY;
      }
   }

   @Override public void cancelActiveRequests() { this.requests.cancel(); }

   private static JsonObject obj(JsonObject root, String key) {
      try { return root != null && root.has(key) && root.get(key).isJsonObject() ? root.getAsJsonObject(key) : null; }
      catch (RuntimeException ignored) { return null; }
   }
   private static String str(JsonObject root, String key) {
      try { return root != null && root.has(key) && !root.get(key).isJsonNull() ? root.get(key).getAsString().trim() : ""; }
      catch (RuntimeException ignored) { return ""; }
   }
   private static String enc(String v) { return URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8); }
   private static String baseLanguage(String value) {
      String v = value == null ? "en" : value.trim().replace('_', '-');
      int dash = v.indexOf('-');
      return dash > 0 ? v.substring(0, dash) : (v.isBlank() ? "en" : v);
   }
}
