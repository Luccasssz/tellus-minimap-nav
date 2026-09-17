package com.yucareux.tellusminimap.client.geo;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.client.atlas.AtlasGatewayAuth;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import com.yucareux.tellusminimap.world.data.source.ReverseGeocoder;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/**
 * Reverse-geocoding adapter for operator-controlled Atlas Gateways.
 *
 * <p>It reuses the existing {@code /geo/context} contract, so users who already configured a
 * regional/global Atlas endpoint automatically get a first-party reverse-geocoding lane without
 * another API setting. The gateway is optional; an empty endpoint list returns {@code null}.</p>
 */
final class AtlasGatewayReverseGeocoder implements ReverseGeocoder {
   private static final int MAX_RESPONSE_BYTES = 512 * 1024;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();

   boolean isConfigured() { return !endpoints().isEmpty(); }

   @Override
   public CompletableFuture<Result> reverse(double latitude, double longitude, Locale locale) {
      List<String> endpoints = endpoints();
      if (endpoints.isEmpty()) return CompletableFuture.completedFuture(null);
      long token = this.requests.generation();
      List<CompletableFuture<Result>> attempts = new ArrayList<>(endpoints.size());
      for (String base : endpoints) {
         try {
            attempts.add(CompletableFuture.supplyAsync(
               () -> this.query(base, latitude, longitude, locale, token),
               DataAsyncScheduler.reverseGeocodingExecutor()
            ).exceptionally(error -> null));
         } catch (RejectedExecutionException busy) {
            attempts.add(CompletableFuture.completedFuture(null));
         }
      }
      return firstUseful(attempts, 0);
   }

   private static CompletableFuture<Result> firstUseful(List<CompletableFuture<Result>> attempts, int index) {
      if (index >= attempts.size()) return CompletableFuture.completedFuture(null);
      return attempts.get(index).thenCompose(value -> useful(value)
         ? CompletableFuture.completedFuture(value)
         : firstUseful(attempts, index + 1));
   }

   private Result query(String base, double latitude, double longitude, Locale locale, long token) {
      try {
         if (!this.requests.isCurrent(token)) throw new CancellationException("Atlas reverse request cancelled");
         String lang = locale == null ? "en" : locale.toLanguageTag();
         URI uri = URI.create(base + "/geo/context?lat=" + enc(String.format(Locale.ROOT, "%.6f", latitude))
            + "&lon=" + enc(String.format(Locale.ROOT, "%.6f", longitude)) + "&lang=" + enc(lang));
         if (!"https".equalsIgnoreCase(uri.getScheme()) && !isLocalDevelopment(uri)) return null;
         DataHttpTransport.Response response = DataHttpTransport.get(
            uri, this.requests, token, 2200, 4200, MAX_RESPONSE_BYTES,
            "TellusMinimap/0.0.1 (Minecraft Mod; Atlas reverse geocoder)",
            AtlasGatewayAuth.headers(uri, Map.of("Accept", "application/json"))
         );
         if (response.status() != 200) return null;
         JsonElement parsed = JsonParser.parseString(response.utf8());
         return parsed.isJsonObject() ? fromContextJson(parsed.getAsJsonObject()) : null;
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (IOException | RuntimeException ignored) {
         return null;
      }
   }

   static Result fromContextJson(JsonObject root) {
      if (root == null) return null;
      Map<String, String> address = new LinkedHashMap<>();
      String country = str(root, "country");
      String code = first(root, "countryCode", "country_code");
      String admin1 = str(root, "admin1");
      String admin2 = str(root, "admin2");
      String admin3 = str(root, "admin3");
      String town = str(root, "town");
      String village = str(root, "village");
      String neighbourhood = first(root, "neighbourhood", "neighborhood");
      String ocean = str(root, "ocean");
      String sea = str(root, "sea");
      put(address, "country", country);
      put(address, "country_code", code);
      put(address, "admin1", admin1);
      put(address, "admin2", admin2);
      put(address, "admin3", admin3);
      put(address, "state", admin1);
      put(address, "province", admin1);
      put(address, "county", admin2);
      put(address, "district", admin3);
      put(address, "town", town);
      put(address, "village", village);
      put(address, "neighbourhood", neighbourhood);
      put(address, "ocean", ocean);
      put(address, "sea", sea);
      String display = firstNonBlank(village, town, admin3, admin2, admin1, sea, ocean, country);
      String provider = str(root, "provider");
      if (provider.isBlank()) provider = "atlas-gateway";
      Result result = new Result(provider.startsWith("atlas") ? provider : "atlas-gateway:" + provider, display, code, address);
      return useful(result) ? result : null;
   }

   private static List<String> endpoints() {
      LinkedHashSet<String> values = new LinkedHashSet<>();
      add(values, ClientConfig.configuredAtlasRegionalEndpoint());
      add(values, ClientConfig.configuredAtlasGlobalEndpoint());
      return List.copyOf(values);
   }

   private static void add(LinkedHashSet<String> values, String raw) {
      if (raw == null || raw.isBlank()) return;
      String value = raw.trim();
      while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
      if (!value.isBlank()) values.add(value);
   }

   private static boolean isLocalDevelopment(URI uri) {
      String host = uri.getHost();
      return "http".equalsIgnoreCase(uri.getScheme()) && host != null
         && (host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1"));
   }

   private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
   private static String str(JsonObject root, String key) {
      try { return root.has(key) && !root.get(key).isJsonNull() ? root.get(key).getAsString().trim() : ""; }
      catch (RuntimeException ignored) { return ""; }
   }
   private static String first(JsonObject root, String... keys) {
      for (String key : keys) { String value = str(root, key); if (!value.isBlank()) return value; }
      return "";
   }
   private static String firstNonBlank(String... values) {
      for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }
   private static void put(Map<String, String> map, String key, String value) {
      if (value != null && !value.isBlank()) map.put(key, value.trim());
   }
   private static boolean useful(Result result) {
      if (result == null) return false;
      if (result.displayName() != null && !result.displayName().isBlank()) return true;
      return result.address() != null && result.address().values().stream().anyMatch(v -> v != null && !v.isBlank());
   }

   @Override public void cancelActiveRequests() { this.requests.cancel(); }
}
