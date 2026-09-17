package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/**
 * Baidu Baike encyclopedia provider.
 *
 * <p>When an AppBuilder API key is configured, the official Baidu Baike API is preferred. Public
 * Baike HTML parsing is an explicit experimental fallback and is disabled by default; Tellus never
 * silently turns every installation into a crawler. When the player enables that fallback, captcha
 * or safety-verification pages are treated as unavailable rather than being displayed as
 * encyclopedia content.</p>
 */
public final class BaiduBaikeKnowledgeProvider implements GeoKnowledgeProvider {
   private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
   private final ReverseGeocodeKnowledgeProvider placeResolver = ReverseGeocodeKnowledgeProvider.onlineIndependent();
   private final Object requestLock = new Object();
   private final DataAsyncScheduler.LatestOnlyExecutor executor = DataAsyncScheduler.latestInteractive("baidu-baike-knowledge");
   private TargetRequests activeTarget;

   public boolean isConfigured() {
      return !ClientConfig.configuredBaiduBaikeApiKey().isBlank();
   }

   @Override
   public CompletableFuture<Optional<GeoArticle>> findNearest(double latitude, double longitude, String language) {
      if (!validCoordinate(latitude, longitude)) return CompletableFuture.completedFuture(Optional.<GeoArticle>empty());
      return this.placeResolver.findNearest(latitude, longitude, language).thenCompose(place -> {
         if (place.isEmpty() || place.get().title().isBlank()) return CompletableFuture.completedFuture(Optional.<GeoArticle>empty());
         return this.findByTitle(place.get().title(), latitude, longitude, language);
      });
   }

   /** Query a known place/entity title directly, avoiding a redundant reverse-geocode round trip. */
   public CompletableFuture<Optional<GeoArticle>> findByTitle(
      String title, double latitude, double longitude, String language
   ) {
      String placeName = title == null ? "" : title.trim();
      if (placeName.isBlank() || !validCoordinate(latitude, longitude)) {
         return CompletableFuture.completedFuture(Optional.<GeoArticle>empty());
      }
      DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
      LookupRequest lookup = new LookupRequest(requests);
      this.register(latitude, longitude, lookup);
      long token = requests.generation();
      try {
         CompletableFuture<Optional<GeoArticle>> future = this.executor.submit(() -> {
            try {
               // Reverse geocoders outside mainland China frequently return Traditional-Chinese
               // administrative names while Baidu's canonical lemma uses Simplified Chinese. Try
               // both spellings before declaring the place unavailable.
               List<String> variants = GeoTitleAliases.lookupVariants(placeName).stream().distinct().limit(2L).toList();
               for (String variant : variants) {
                  checkCancelled(requests, token);
                  Optional<GeoArticle> official = this.fetchOfficial(variant, latitude, longitude, requests, token);
                  if (official.isPresent() && GeoTitleAliases.requestedCanResolveTo(placeName, official.get().title())) return official;
               }
               // Public HTML scraping is intentionally opt-in. The official API is the default;
               // site terms/robots rules can change independently of this mod, so we fail closed
               // instead of silently turning every client into a crawler.
               if (ClientConfig.allowPublicKnowledgeWebFallback() && ClientConfig.knowledgeWebSourceEnabled("baidu")) {
                  for (String variant : variants) {
                     checkCancelled(requests, token);
                     Optional<GeoArticle> publicPage = this.fetchPublicPage(variant, latitude, longitude, requests, token);
                     if (publicPage.isPresent() && GeoTitleAliases.requestedCanResolveTo(placeName, publicPage.get().title())) return publicPage;
                  }
               }
               return Optional.<GeoArticle>empty();
            } catch (CancellationException cancelled) {
               throw cancelled;
            } catch (Exception error) {
               TellusMinimap.LOGGER.debug("Baidu Baike lookup failed for '{}': {}", placeName, error.getMessage());
               return Optional.<GeoArticle>empty();
            }
         });
         lookup.attach(future);
         future.whenComplete((result, error) -> this.unregister(lookup));
         return future.exceptionally(error -> Optional.empty());
      } catch (RejectedExecutionException busy) {
         this.unregister(lookup);
         return CompletableFuture.completedFuture(Optional.<GeoArticle>empty());
      }
   }

   private Optional<GeoArticle> fetchOfficial(
      String placeName, double latitude, double longitude, DataHttpTransport.RequestGroup requests, long token
   ) throws IOException {
      String apiKey = ClientConfig.configuredBaiduBaikeApiKey().trim();
      if (apiKey.isBlank()) return Optional.<GeoArticle>empty();
      String endpoint = ClientConfig.configuredBaiduBaikeEndpoint().trim();
      if (endpoint.isBlank()) return Optional.<GeoArticle>empty();
      URI base;
      try { base = URI.create(endpoint); }
      catch (RuntimeException invalid) { return Optional.<GeoArticle>empty(); }
      if (!"https".equalsIgnoreCase(base.getScheme())) return Optional.<GeoArticle>empty();

      String separator = endpoint.contains("?") ? "&" : "?";
      String url = endpoint + separator + "search_type=lemmaTitle&search_key="
         + URLEncoder.encode(placeName, StandardCharsets.UTF_8);
      JsonObject root = this.readJson(URI.create(url), apiKey, requests, token);
      String code = string(root, "code");
      if (!code.isBlank() && !"0".equals(code)) return Optional.<GeoArticle>empty();
      JsonObject result = object(root, "result");
      if (result == null) return Optional.<GeoArticle>empty();

      String title = string(result, "lemma_title");
      String description = string(result, "lemma_desc");
      String summary = string(result, "summary");
      if (summary.isBlank()) summary = string(result, "abstract_plain");
      String imageUrl = string(result, "pic_url");
      String sourceUrl = string(result, "url");
      if (title.isBlank() || (summary.isBlank() && description.isBlank()) || !titleMatches(placeName, title)) {
         return Optional.<GeoArticle>empty();
      }

      int lemmaId = intValue(result, "lemma_id", 0);
      return Optional.of(new GeoArticle(
         "baidu:" + lemmaId,
         title,
         description,
         summary,
         latitude,
         longitude,
         Double.POSITIVE_INFINITY,
         imageUrl,
         "",
         "",
         "",
         "百度百科",
         sourceUrl,
         List.of()
      ));
   }

   private Optional<GeoArticle> fetchPublicPage(
      String placeName, double latitude, double longitude, DataHttpTransport.RequestGroup requests, long token
   ) throws IOException {
      BaiduBaikeWebClient.Page page = BaiduBaikeWebClient.fetch(placeName, requests, token);
      if (page.empty() || !titleMatches(placeName, page.title())) return Optional.<GeoArticle>empty();
      String stableId = Integer.toUnsignedString(compact(page.title()).hashCode(), 36);
      return Optional.of(new GeoArticle(
         "baidu-web:" + stableId,
         page.title(),
         page.description(),
         page.summary(),
         latitude,
         longitude,
         Double.POSITIVE_INFINITY,
         page.imageUrl(),
         "",
         "",
         "",
         "百度百科",
         page.sourceUrl(),
         List.of()
      ));
   }

   private JsonObject readJson(URI uri, String apiKey, DataHttpTransport.RequestGroup requests, long token) throws IOException {
      checkCancelled(requests, token);
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, requests, token, 2500, 5000, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; Baidu Baike)",
         Map.of("Accept", "application/json", "Authorization", "Bearer " + apiKey)
      );
      checkCancelled(requests, token);
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      return JsonParser.parseString(response.utf8()).getAsJsonObject();
   }

   private static void checkCancelled(DataHttpTransport.RequestGroup requests, long token) {
      if (!requests.isCurrent(token)) {
         throw new CancellationException("Baidu Baike request cancelled");
      }
   }

   @Override
   public void cancelActiveRequests() {
      TargetRequests active;
      synchronized (this.requestLock) {
         active = this.activeTarget;
         this.activeTarget = null;
      }
      if (active != null) active.cancelAll();
      this.placeResolver.cancelActiveRequests();
   }

   private void register(double latitude, double longitude, LookupRequest lookup) {
      TargetRequests stale = null;
      synchronized (this.requestLock) {
         if (this.activeTarget == null || !this.activeTarget.matches(latitude, longitude)) {
            stale = this.activeTarget;
            this.activeTarget = new TargetRequests(latitude, longitude);
         }
         this.activeTarget.requests.add(lookup);
      }
      if (stale != null) stale.cancelAll();
   }

   private void unregister(LookupRequest lookup) {
      synchronized (this.requestLock) {
         if (this.activeTarget == null) return;
         this.activeTarget.requests.remove(lookup);
         if (this.activeTarget.requests.isEmpty()) this.activeTarget = null;
      }
   }

   private static final class TargetRequests {
      private final double latitude;
      private final double longitude;
      private final java.util.Set<LookupRequest> requests = new java.util.HashSet<>();

      private TargetRequests(double latitude, double longitude) {
         this.latitude = latitude;
         this.longitude = longitude;
      }

      private boolean matches(double latitude, double longitude) {
         return Math.abs(this.latitude - latitude) < 0.000001
            && Math.abs(this.longitude - longitude) < 0.000001;
      }

      private void cancelAll() {
         for (LookupRequest request : List.copyOf(this.requests)) request.cancel();
      }
   }

   private static final class LookupRequest {
      private final DataHttpTransport.RequestGroup requests;
      private volatile CompletableFuture<Optional<GeoArticle>> future;
      private volatile boolean cancelled;

      private LookupRequest(DataHttpTransport.RequestGroup requests) { this.requests = requests; }

      private void attach(CompletableFuture<Optional<GeoArticle>> future) {
         this.future = future;
         if (this.cancelled) future.cancel(false);
      }

      private void cancel() {
         this.cancelled = true;
         this.requests.cancel();
         CompletableFuture<Optional<GeoArticle>> attached = this.future;
         if (attached != null) attached.cancel(false);
      }
   }

   private static JsonObject object(JsonObject object, String key) {
      try { return object != null && object.has(key) && object.get(key).isJsonObject() ? object.getAsJsonObject(key) : null; }
      catch (RuntimeException ignored) { return null; }
   }

   private static String string(JsonObject object, String key) {
      try { return object != null && object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString().trim() : ""; }
      catch (RuntimeException ignored) { return ""; }
   }

   private static int intValue(JsonObject object, String key, int fallback) {
      try { return object != null && object.has(key) ? object.get(key).getAsInt() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }

   private static boolean titleMatches(String requested, String actual) {
      // Context-qualified requests such as “湖南省张家界市永定区” may legitimately return the
      // canonical lemma title “永定区”. Traditional/Simplified administrative spellings are also
      // considered equivalent (for example “六甲區” -> “六甲区”).
      return GeoTitleAliases.requestedCanResolveTo(requested, actual);
   }

   private static String compact(String value) {
      return GeoTitleAliases.compact(value);
   }

   private static boolean validCoordinate(double lat, double lon) {
      return Double.isFinite(lat) && Double.isFinite(lon)
         && lat >= -85.05112878 && lat <= 85.05112878
         && lon >= -180.0 && lon <= 180.0;
   }
}
