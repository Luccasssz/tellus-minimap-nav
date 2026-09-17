package com.yucareux.tellusminimap.client.atlas;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.AtlasGatewayProviders;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/** Optional Atlas gateway. A regional instance may be deployed in any network region. */
public final class AtlasGatewayKnowledgeProvider implements GeoKnowledgeProvider {
   private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
   private final boolean regional;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor;

   public AtlasGatewayKnowledgeProvider(boolean regional) {
      this.regional = regional;
      this.executor = DataAsyncScheduler.serialInteractive(regional ? "atlas-regional-knowledge" : "atlas-global-knowledge");
   }

   @Override
   public CompletableFuture<Optional<GeoArticle>> findNearest(double latitude, double longitude, String language) {
      String endpoint = AtlasGatewayProviders.knowledgeEndpoint(this.regional);
      if (endpoint.isBlank()) return CompletableFuture.completedFuture(Optional.empty());
      long cancellationToken = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> {
            try {
               this.checkCancelled(cancellationToken);
               String query = String.format(Locale.ROOT, "lat=%.6f&lon=%.6f&lang=%s", latitude, longitude,
                  URLEncoder.encode(language == null ? "en" : language, StandardCharsets.UTF_8));
               URI uri = URI.create(endpoint + "/knowledge/nearby?" + query);
               JsonObject root = this.readJson(uri, cancellationToken);
               return parse(root, latitude, longitude);
            } catch (CancellationException cancelled) {
               throw cancelled;
            } catch (Exception error) {
               TellusMinimap.LOGGER.debug("Atlas knowledge gateway failed: {}", error.getMessage());
               return Optional.empty();
            }
         }, this.executor);
      } catch (RejectedExecutionException busy) {
         TellusMinimap.LOGGER.debug("Atlas knowledge queue is full; skipping one lookup");
         return CompletableFuture.completedFuture(Optional.empty());
      }
   }

   private static Optional<GeoArticle> parse(JsonObject root, double requestedLatitude, double requestedLongitude) {
      if (root == null || !root.has("title")) return Optional.empty();
      List<GeoArticle.GeoFact> facts = new ArrayList<>();
      if (root.has("facts") && root.get("facts").isJsonArray()) {
         JsonArray values = root.getAsJsonArray("facts");
         values.forEach(element -> {
            if (element.isJsonObject()) {
               JsonObject fact = element.getAsJsonObject();
               facts.add(new GeoArticle.GeoFact(string(fact, "label"), string(fact, "value")));
            }
         });
      }
      JsonObject image = root.has("image") && root.get("image").isJsonObject() ? root.getAsJsonObject("image") : new JsonObject();
      String title = string(root, "title");
      double latitude = number(root, "latitude", Double.NaN);
      double longitude = number(root, "longitude", Double.NaN);
      if (title.isBlank() || !validCoordinate(latitude, longitude)) return Optional.empty();
      facts.removeIf(fact -> fact.label().isBlank() || fact.value().isBlank());
      double matchDistanceMeters = number(root, "distance_m", haversineMeters(requestedLatitude, requestedLongitude, latitude, longitude));
      if (!Double.isFinite(matchDistanceMeters) || matchDistanceMeters < 0.0) matchDistanceMeters = haversineMeters(requestedLatitude, requestedLongitude, latitude, longitude);
      return Optional.of(new GeoArticle(
         string(root, "id"), title, string(root, "description"), string(root, "summary"),
         latitude, longitude, matchDistanceMeters, string(image, "url"), string(image, "caption"),
         string(image, "author"), string(image, "license"), string(root, "source_name"), string(root, "source_url"), facts
      ));
   }

   private JsonObject readJson(URI uri, long cancellationToken) throws IOException {
      this.checkCancelled(cancellationToken);
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, cancellationToken, 3000, 6000, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 AtlasClient", AtlasGatewayAuth.headers(uri, Map.of("Accept", "application/json"))
      );
      this.checkCancelled(cancellationToken);
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      return JsonParser.parseString(response.utf8()).getAsJsonObject();
   }

   private void checkCancelled(long token) {
      if (!this.requests.isCurrent(token)) {
         throw new CancellationException("Atlas knowledge request cancelled");
      }
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }

   private static String string(JsonObject object, String key) { try { return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : ""; } catch (RuntimeException ignored) { return ""; } }
   private static double number(JsonObject object, String key, double fallback) { try { return object.has(key) ? object.get(key).getAsDouble() : fallback; } catch (RuntimeException ignored) { return fallback; } }
   private static boolean validCoordinate(double lat, double lon) { return Double.isFinite(lat) && Double.isFinite(lon) && lat >= -85.05112878 && lat <= 85.05112878 && lon >= -180.0 && lon <= 180.0; }
   private static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
      double p1 = Math.toRadians(lat1);
      double p2 = Math.toRadians(lat2);
      double dp = Math.toRadians(lat2 - lat1);
      double dl = Math.toRadians(lon2 - lon1);
      double h = Math.sin(dp / 2.0) * Math.sin(dp / 2.0) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2.0) * Math.sin(dl / 2.0);
      return 6371008.8 * 2.0 * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0.0, 1.0 - h)));
   }
}
