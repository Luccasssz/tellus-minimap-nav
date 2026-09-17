package com.yucareux.tellusminimap.world.data.source;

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
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Optional Geoapify reverse-geocoding source.
 *
 * <p>Geoapify requires an API key. Tellus only enables this source after the player supplies one;
 * the key is kept in the separate credential store.  The requested language follows the current
 * Minecraft language through the {@link Locale} passed by the client geocoding lane.</p>
 */
public final class GeoapifyReverseGeocoder implements ReverseGeocoder {
   private static final String ENDPOINT = "https://api.geoapify.com/v1/geocode/reverse";
   private static final int CONNECT_TIMEOUT_MS = 4500;
   private static final int READ_TIMEOUT_MS = 8000;
   private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final Executor executor = DataAsyncScheduler.serialReverseGeocoding("geoapify-reverse");
   private final String apiKey;
   private volatile String lastFailure = "";

   public GeoapifyReverseGeocoder(String apiKey) {
      this.apiKey = apiKey == null ? "" : apiKey.trim();
   }

   @Override
   public CompletableFuture<Result> reverse(double latitude, double longitude, Locale locale) {
      if (this.apiKey.isBlank()) return CompletableFuture.completedFuture(null);
      double safeLatitude = Math.max(-85.05112878, Math.min(85.05112878, latitude));
      double safeLongitude = wrapLongitude(longitude);
      Locale safeLocale = locale == null ? Locale.getDefault() : locale;
      long generation = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> this.query(safeLatitude, safeLongitude, safeLocale, generation), this.executor);
      } catch (RejectedExecutionException rejected) {
         this.lastFailure = "executor busy";
         return CompletableFuture.completedFuture(null);
      }
   }

   private Result query(double latitude, double longitude, Locale locale, long generation) {
      try {
         this.checkCancelled(generation);
         String lang = locale.getLanguage();
         if (lang == null || lang.isBlank()) lang = "en";
         String url = ENDPOINT
            + "?lat=" + enc(Double.toString(latitude))
            + "&lon=" + enc(Double.toString(longitude))
            + "&lang=" + enc(lang)
            + "&format=json&apiKey=" + enc(this.apiKey);
         DataHttpTransport.Response response = DataHttpTransport.get(
            URI.create(url), this.requests, generation, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_RESPONSE_BYTES,
            "TellusMinimap/0.0.1 (Minecraft Mod; Geoapify reverse geocoder)", Map.of("Accept", "application/json")
         );
         this.checkCancelled(generation);
         if (response.status() != 200) throw new IOException("HTTP " + response.status());
         JsonElement root = JsonParser.parseString(response.utf8());
         Result result = parseResponse(root);
         this.lastFailure = result == null ? "no useful result" : "";
         return result;
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (IOException error) {
         this.lastFailure = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
         TellusMinimap.LOGGER.debug("Geoapify reverse geocoder unavailable: {}", this.lastFailure);
         return null;
      } catch (RuntimeException invalid) {
         this.lastFailure = "invalid response";
         TellusMinimap.LOGGER.debug("Geoapify reverse geocoder returned invalid data", invalid);
         return null;
      }
   }

   /** Package-visible for deterministic parser fixtures. */
   static Result parseResponse(JsonElement element) {
      if (element == null || !element.isJsonObject()) return null;
      JsonObject root = element.getAsJsonObject();
      JsonObject row = null;
      if (root.has("results") && root.get("results").isJsonArray()) {
         JsonArray results = root.getAsJsonArray("results");
         if (!results.isEmpty() && results.get(0).isJsonObject()) row = results.get(0).getAsJsonObject();
      }
      if (row == null) return null;

      String country = str(row, "country");
      String code = str(row, "country_code").toLowerCase(Locale.ROOT);
      String state = first(row, "state", "state_code");
      String county = str(row, "county");
      String city = first(row, "city", "town", "village");
      String district = first(row, "district", "suburb");
      boolean mainlandChina = code.equals("cn");
      boolean hkMoTw = code.equals("tw") || code.equals("hk") || code.equals("mo");

      String admin1 = state;
      String admin2;
      String admin3;
      if (mainlandChina) {
         admin2 = firstNonBlank(city, county);
         admin3 = firstDistinct(firstNonBlank(county, district), admin2, admin1, country);
      } else if (hkMoTw) {
         admin2 = firstNonBlank(city, county);
         admin3 = firstDistinct(firstNonBlank(district, county), admin2, admin1, country);
      } else {
         admin2 = firstNonBlank(county, city);
         admin3 = firstDistinct(firstNonBlank(district, city), admin2, admin1, country);
      }

      Map<String, String> address = new LinkedHashMap<>();
      put(address, "country", country);
      put(address, "country_code", code);
      put(address, "admin1", admin1);
      put(address, "admin2", admin2);
      put(address, "admin3", admin3);
      put(address, "state", state);
      put(address, "county", county);
      put(address, "city", city);
      put(address, "district", district);
      put(address, "locality", first(row, "suburb", "quarter", "neighbourhood"));

      String display = first(row, "formatted", "address_line2", "address_line1");
      if (display.isBlank()) display = firstNonBlank(admin3, admin2, city, admin1, country);
      if (display.isBlank()) return null;
      return new Result("geoapify", display, code, address);
   }

   public String lastFailure() { return this.lastFailure; }

   @Override
   public void cancelActiveRequests() { this.requests.cancel(); }

   private void checkCancelled(long generation) {
      if (!this.requests.isCurrent(generation)) throw new CancellationException("Geoapify reverse-geocoding request cancelled");
   }

   private static String enc(String value) { return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8); }
   private static String str(JsonObject row, String key) {
      try { return row.has(key) && !row.get(key).isJsonNull() && row.get(key).isJsonPrimitive() ? row.get(key).getAsString().trim() : ""; }
      catch (RuntimeException ignored) { return ""; }
   }
   private static String first(JsonObject row, String... keys) {
      for (String key : keys) { String value = str(row, key); if (!value.isBlank()) return value; }
      return "";
   }
   private static String firstNonBlank(String... values) {
      for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }
   private static String firstDistinct(String value, String... parents) {
      String candidate = value == null ? "" : value.trim();
      if (candidate.isBlank()) return "";
      for (String parent : parents) if (parent != null && candidate.equalsIgnoreCase(parent.trim())) return "";
      return candidate;
   }
   private static void put(Map<String, String> map, String key, String value) {
      if (value != null && !value.isBlank()) map.put(key, value.trim());
   }
   private static double wrapLongitude(double longitude) {
      if (!Double.isFinite(longitude)) return 0.0;
      double wrapped = longitude % 360.0;
      if (wrapped > 180.0) wrapped -= 360.0;
      if (wrapped < -180.0) wrapped += 360.0;
      return wrapped;
   }
}
