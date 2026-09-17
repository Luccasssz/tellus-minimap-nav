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
 * Zero-key OpenStreetMap/Photon reverse-geocoding fallback.
 *
 * <p>This provider exists for one narrow reason: the minimap must still be able to resolve a stable
 * county/district/city-like administrative label when the operator/regional source is
 * unavailable or rejects virtual-world coordinates. Photon returns GeoJSON address properties and
 * supports language selection; street/house fields are deliberately ignored here.</p>
 */
public final class PhotonReverseGeocoder implements ReverseGeocoder {
   private static final String REVERSE_URL = "https://photon.komoot.io/reverse?lat=%s&lon=%s&lang=%s&limit=1";
   private static final String REVERSE_URL_DEFAULT_LANGUAGE = "https://photon.komoot.io/reverse?lat=%s&lon=%s&limit=1";
   private static final int CONNECT_TIMEOUT_MS = 2800;
   private static final int READ_TIMEOUT_MS = 4800;
   private static final int MAX_RESPONSE_BYTES = 768 * 1024;

   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final Executor executor = DataAsyncScheduler.serialReverseGeocoding("photon-reverse");
   private volatile String lastFailure = "";

   @Override
   public CompletableFuture<Result> reverse(double latitude, double longitude, Locale locale) {
      double safeLatitude = clamp(latitude, -85.05112878, 85.05112878);
      double safeLongitude = wrapLongitude(longitude);
      Locale safeLocale = locale == null ? Locale.getDefault() : locale;
      long token = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> this.query(safeLatitude, safeLongitude, safeLocale, token), this.executor);
      } catch (RejectedExecutionException rejected) {
         this.lastFailure = "executor busy";
         return CompletableFuture.completedFuture(null);
      }
   }

   private Result query(double latitude, double longitude, Locale locale, long token) {
      try {
         this.checkCancelled(token);
         String language = locale.getLanguage();
         if (language == null || language.isBlank()) language = "en";
         URI uri = URI.create(String.format(
            Locale.ROOT,
            REVERSE_URL,
            Double.toString(latitude),
            Double.toString(longitude),
            URLEncoder.encode(language, StandardCharsets.UTF_8)
         ));
         DataHttpTransport.Response response = this.get(uri, token, locale);
         this.checkCancelled(token);
         boolean languageFallback = false;
         // Public Photon deployments may reject a requested language that was not imported into
         // that instance. A language preference must not turn an otherwise valid reverse lookup
         // into a blank HUD, so retry exactly once using the instance default language.
         if (response.status() == 400) {
            languageFallback = true;
            URI fallback = URI.create(String.format(
               Locale.ROOT,
               REVERSE_URL_DEFAULT_LANGUAGE,
               Double.toString(latitude),
               Double.toString(longitude)
            ));
            response = this.get(fallback, token, locale);
            this.checkCancelled(token);
         }
         if (response.status() != 200) {
            this.lastFailure = "HTTP " + response.status();
            return null;
         }
         JsonElement parsed = JsonParser.parseString(response.utf8());
         Result result = parsed.isJsonObject() ? parseResponse(parsed.getAsJsonObject()) : null;
         if (result != null && languageFallback) {
            result = new Result("photon-fallback", result.displayName(), result.countryCode(), result.address());
         }
         this.lastFailure = result == null ? "no useful result" : "";
         return result;
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (IOException error) {
         this.checkCancelled(token);
         this.lastFailure = compactError(error);
         TellusMinimap.LOGGER.debug("Photon reverse geocoder failed: {}", this.lastFailure, error);
      } catch (RuntimeException error) {
         this.lastFailure = "invalid response";
         TellusMinimap.LOGGER.debug("Photon reverse geocoder returned invalid data", error);
      }
      return null;
   }

   private DataHttpTransport.Response get(URI uri, long token, Locale locale) throws IOException {
      String language = locale == null ? "en" : locale.toLanguageTag();
      return DataHttpTransport.get(
         uri, this.requests, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; Photon reverse geocoder)",
         Map.of("Accept", "application/geo+json, application/json", "Accept-Language", language)
      );
   }

   /** Package-visible for deterministic parser tests. */
   static Result parseResponse(JsonObject root) {
      if (root == null) return null;
      JsonArray features = root.getAsJsonArray("features");
      if (features == null || features.size() == 0 || !features.get(0).isJsonObject()) return null;
      JsonObject feature = features.get(0).getAsJsonObject();
      JsonObject props = feature.getAsJsonObject("properties");
      if (props == null) return null;

      String country = str(props, "country");
      String countryCode = str(props, "countrycode");
      String state = str(props, "state");
      String county = firstNonBlank(str(props, "county"), str(props, "state_district"));
      String rawCity = str(props, "city");
      String town = str(props, "town");
      String village = str(props, "village");
      String hamlet = str(props, "hamlet");
      String locality = str(props, "locality");
      String city = firstNonBlank(rawCity, town, village, hamlet, locality);
      String district = firstNonBlank(str(props, "district"), str(props, "city_district"), str(props, "borough"));
      String name = str(props, "name");

      // Photon properties are not guaranteed to expose explicit OSM admin levels. Keep the same
      // stable three-bucket contract consumed by AddressNormalizer: state -> county/prefecture ->
      // district/city. Never promote street, house or suburb fields into the minimap label.
      String code = countryCode.toLowerCase(Locale.ROOT);
      String admin2;
      String admin3;
      if (code.equals("cn") || code.equals("tw") || code.equals("hk") || code.equals("mo")) {
         // In East-Asian Photon results, `city` is normally the prefecture/municipality and
         // `county`/`district` is the county/district below it. Preserve that order explicitly.
         admin2 = !same(city, state) ? city : "";
         admin3 = firstNonBlank(district, county);
         if (same(admin3, admin2) || same(admin3, state)) admin3 = "";
      } else {
         admin2 = county;
         if (admin2.isBlank() && !same(city, state)) admin2 = city;
         admin3 = district;
         if (admin3.isBlank() && !same(city, admin2) && !same(city, state)) admin3 = city;
      }
      if (admin3.isBlank() && !same(name, admin2) && !same(name, state) && looksAdministrativeName(props)) admin3 = name;

      Map<String, String> address = new LinkedHashMap<>();
      put(address, "country", country);
      put(address, "country_code", countryCode);
      put(address, "admin1", state);
      put(address, "admin2", admin2);
      put(address, "admin3", admin3);
      put(address, "state", state);
      put(address, "province", state);
      put(address, "county", admin2);
      put(address, "district", admin3);
      put(address, "city", city);
      put(address, "town", town);
      put(address, "village", village);
      put(address, "hamlet", hamlet);
      put(address, "locality", locality);

      String display = firstNonBlank(admin3, city, admin2, state, country, name);
      if (display.isBlank() && address.isEmpty()) return null;
      return new Result("photon", display, countryCode, address);
   }

   private static boolean looksAdministrativeName(JsonObject props) {
      String value = str(props, "osm_value").toLowerCase(Locale.ROOT);
      return value.equals("administrative") || value.equals("city") || value.equals("town")
         || value.equals("village") || value.equals("hamlet") || value.equals("locality")
         || value.equals("municipality") || value.equals("county") || value.equals("district");
   }

   public String lastFailure() { return this.lastFailure; }
   void clearFailure() { this.lastFailure = ""; }

   private static String compactError(Throwable error) {
      String name = error == null ? "I/O error" : error.getClass().getSimpleName();
      String message = error == null || error.getMessage() == null ? "" : error.getMessage().trim();
      return message.isBlank() ? name : name + ": " + message;
   }

   private static String str(JsonObject object, String key) {
      try {
         if (object != null && object.has(key) && !object.get(key).isJsonNull() && object.get(key).isJsonPrimitive()) {
            return object.get(key).getAsString().trim();
         }
      } catch (RuntimeException ignored) {}
      return "";
   }

   private static String firstNonBlank(String... values) {
      for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }

   private static void put(Map<String, String> map, String key, String value) {
      if (value != null && !value.isBlank()) map.put(key, value.trim());
   }

   private static boolean same(String a, String b) {
      return a != null && b != null && !a.isBlank() && a.trim().equalsIgnoreCase(b.trim());
   }

   private static double clamp(double value, double min, double max) {
      if (!Double.isFinite(value)) return 0.0;
      return Math.max(min, Math.min(max, value));
   }

   private static double wrapLongitude(double longitude) {
      if (!Double.isFinite(longitude)) return 0.0;
      double wrapped = longitude % 360.0;
      if (wrapped > 180.0) wrapped -= 360.0;
      else if (wrapped < -180.0) wrapped += 360.0;
      return wrapped;
   }

   private void checkCancelled(long token) {
      if (!this.requests.isCurrent(token)) throw new CancellationException("Photon reverse-geocoding request cancelled");
   }

   @Override
   public void cancelActiveRequests() { this.requests.cancel(); }
}
