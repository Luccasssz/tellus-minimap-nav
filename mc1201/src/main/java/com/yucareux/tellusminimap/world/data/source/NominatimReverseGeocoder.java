package com.yucareux.tellusminimap.world.data.source;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.SocketTimeoutException;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class NominatimReverseGeocoder implements ReverseGeocoder {
   private static final int CONNECT_TIMEOUT_MS = 3000;
   private static final int READ_TIMEOUT_MS = 4200;
   private static final int TIMEOUT_RETRIES = 0;
   private static final int RETRY_BACKOFF_MS = 300;
   private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
   private static final int FAILURES_BEFORE_OPEN = 2;
   private static final long CIRCUIT_OPEN_NANOS = 60_000_000_000L;
   private static final AtomicInteger CONSECUTIVE_FAILURES = new AtomicInteger();
   private static final AtomicLong CIRCUIT_OPEN_UNTIL_NANOS = new AtomicLong();
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final Executor executor = DataAsyncScheduler.serialReverseGeocoding("nominatim-reverse");
   private volatile String lastFailure = "";

   @Override
   public CompletableFuture<ReverseGeocoder.Result> reverse(double latitude, double longitude, Locale locale) {
      return this.reverseAtZoom(latitude, longitude, locale, 16);
   }

   /** Reverse-geocodes at an explicit Nominatim address zoom. */
   public CompletableFuture<ReverseGeocoder.Result> reverseAtZoom(double latitude, double longitude, Locale locale, int zoom) {
      double safeLatitude = clamp(latitude, -85.05112878, 85.05112878);
      double safeLongitude = wrapLongitude(longitude);
      Locale safeLocale = locale == null ? Locale.getDefault() : locale;
      int safeZoom = Math.max(0, Math.min(18, zoom));
      if (circuitOpen(System.nanoTime())) {
         this.lastFailure = "temporarily unavailable";
         return CompletableFuture.completedFuture(null);
      }
      long cancellationToken = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> this.query(safeLatitude, safeLongitude, safeLocale, safeZoom, cancellationToken), this.executor);
      } catch (RejectedExecutionException rejected) {
         this.lastFailure = "executor busy";
         return CompletableFuture.completedFuture(null);
      }
   }

   private ReverseGeocoder.Result query(double latitude, double longitude, Locale locale, int zoom, long cancellationToken) {
      try {
         this.checkCancelled(cancellationToken);
         JsonElement element = this.request(latitude, longitude, locale, zoom, cancellationToken);
         if (!element.isJsonObject()) {
            this.lastFailure = "invalid response";
            return null;
         }

         JsonObject root = element.getAsJsonObject();
         String displayName = getString(root, "display_name");
         Map<String, String> address = new LinkedHashMap<>();
         JsonObject addressObject = root.has("address") && root.get("address").isJsonObject() ? root.getAsJsonObject("address") : null;
         if (addressObject != null) {
            for (Map.Entry<String, JsonElement> entry : addressObject.entrySet()) {
               JsonElement value = entry.getValue();
               if (value != null && value.isJsonPrimitive()) {
                  String text = value.getAsString();
                  if (text != null && !text.isBlank()) {
                     address.put(entry.getKey(), text.trim());
                  }
               }
            }
         }

         String countryCode = address.getOrDefault("country_code", getString(root, "country_code"));
         addAdministrativeAliases(address, countryCode);
         this.lastFailure = "";
         recordSuccess();
         return new ReverseGeocoder.Result("nominatim", displayName, countryCode, address);
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (SocketTimeoutException exception) {
         this.lastFailure = "timeout";
         boolean opened = recordFailure(System.nanoTime());
         TellusMinimap.LOGGER.warn(opened
            ? "Nominatim reverse geocoder timed out; pausing requests for 60 seconds"
            : "Nominatim reverse geocoder timed out");
         TellusMinimap.LOGGER.debug("Nominatim reverse geocoder timeout details", exception);
      } catch (IOException exception) {
         this.checkCancelled(cancellationToken);
         this.lastFailure = compactError(exception);
         recordFailure(System.nanoTime());
         TellusMinimap.LOGGER.warn("Nominatim reverse geocoder failed: {}", exception.getMessage());
         TellusMinimap.LOGGER.debug("Nominatim reverse geocoder failure details", exception);
      } catch (RuntimeException exception) {
         this.lastFailure = "invalid response";
         TellusMinimap.LOGGER.warn("Nominatim reverse geocoder returned an invalid response");
         TellusMinimap.LOGGER.debug("Nominatim reverse geocoder parse failure details", exception);
      }

      return null;
   }

   static boolean circuitOpen(long nowNanos) {
      long until = CIRCUIT_OPEN_UNTIL_NANOS.get();
      if (until == 0L) return false;
      if (nowNanos < until) return true;
      CIRCUIT_OPEN_UNTIL_NANOS.compareAndSet(until, 0L);
      CONSECUTIVE_FAILURES.set(0);
      return false;
   }

   private static boolean recordFailure(long nowNanos) {
      if (CONSECUTIVE_FAILURES.incrementAndGet() < FAILURES_BEFORE_OPEN) return false;
      CIRCUIT_OPEN_UNTIL_NANOS.set(nowNanos + CIRCUIT_OPEN_NANOS);
      return true;
   }

   private static void recordSuccess() {
      CONSECUTIVE_FAILURES.set(0);
      CIRCUIT_OPEN_UNTIL_NANOS.set(0L);
   }

   static void resetCircuitForTests() { recordSuccess(); }
   static boolean recordFailureForTests(long nowNanos) { return recordFailure(nowNanos); }

   private JsonElement request(double latitude, double longitude, Locale locale, int zoom, long cancellationToken) throws IOException {
      String language = URLEncoder.encode(locale.toLanguageTag(), StandardCharsets.UTF_8);
      URI uri = NominatimEndpoint.resolve(String.format(Locale.ROOT,
         "/reverse?format=jsonv2&addressdetails=1&layer=address&lat=%s&lon=%s&zoom=%d&accept-language=%s",
         Double.toString(latitude), Double.toString(longitude), zoom, language
      ));
      IOException lastError = null;

      for (int attempt = 0; attempt <= TIMEOUT_RETRIES; attempt++) {
         this.checkCancelled(cancellationToken);
         NominatimRequestLimiter.awaitPermit();
         this.checkCancelled(cancellationToken);
         try {
            DataHttpTransport.Response response = DataHttpTransport.get(
               uri, this.requests, cancellationToken, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_RESPONSE_BYTES,
               "TellusMinimap/0.0.1 (Minecraft Mod; minimap reverse geocoder)",
               Map.of("Accept", "application/json", "Accept-Language", locale.toLanguageTag())
            );
            this.checkCancelled(cancellationToken);
            if (response.status() == 429) throw new IOException("HTTP 429 rate limited");
            if (response.status() != 200) throw new IOException("HTTP " + response.status());
            return JsonParser.parseString(response.utf8());
         } catch (CancellationException cancelled) {
            throw cancelled;
         } catch (SocketTimeoutException exception) {
            lastError = exception;
            if (attempt >= TIMEOUT_RETRIES) throw exception;
            sleepBeforeRetry();
            this.checkCancelled(cancellationToken);
         }
      }

      throw lastError != null ? lastError : new IOException("Nominatim reverse geocoder request failed");
   }

   private static void sleepBeforeRetry() throws IOException {
      try {
         Thread.sleep(RETRY_BACKOFF_MS);
      } catch (InterruptedException exception) {
         Thread.currentThread().interrupt();
         throw new IOException("Nominatim reverse geocoder retry interrupted", exception);
      }
   }

   public String lastFailure() { return this.lastFailure; }
   void clearFailure() { this.lastFailure = ""; }

   private static void addAdministrativeAliases(Map<String, String> address, String countryCode) {
      if (address == null) return;
      String code = countryCode == null ? "" : countryCode.trim().toLowerCase(Locale.ROOT);
      String state = first(address, "state", "province", "region");
      String city = first(address, "city", "municipality", "town");
      String county = first(address, "county", "state_district", "prefecture");
      String district = first(address, "city_district", "district", "borough");
      String localAdmin = first(address, "localadmin");
      putIfMissing(address, "admin1", state);
      if (code.equals("cn") || code.equals("tw") || code.equals("hk") || code.equals("mo")) {
         putIfMissing(address, "admin2", !same(city, state) ? city : county);
         String deep = !district.isBlank() ? district : (!same(county, city) && !same(county, state) ? county : "");
         putIfMissing(address, "admin3", deep);
         // East-Asian localadmin frequently means township/subdistrict/street-office rather than
         // county/district. Keep it available for TOWN scope but never promote it into ADMIN3.
         String town = first(address, "town", "township");
         if (town.isBlank()) town = localAdmin;
         putIfMissing(address, "town", town);
      } else {
         if (district.isBlank()) district = localAdmin;
         putIfMissing(address, "admin2", !county.isBlank() ? county : (!same(city, state) ? city : ""));
         String deep = !district.isBlank() ? district : (!same(city, county) && !same(city, state) ? city : "");
         putIfMissing(address, "admin3", deep);
      }
   }

   private static String first(Map<String, String> values, String... keys) {
      for (String key : keys) {
         String value = values.get(key);
         if (value != null && !value.isBlank()) return value.trim();
      }
      return "";
   }

   private static void putIfMissing(Map<String, String> values, String key, String value) {
      if (value == null || value.isBlank()) return;
      String current = values.get(key);
      if (current == null || current.isBlank()) values.put(key, value.trim());
   }

   private static boolean same(String a, String b) {
      return a != null && b != null && !a.isBlank() && a.trim().equalsIgnoreCase(b.trim());
   }

   private static String compactError(Throwable error) {
      String message = error == null || error.getMessage() == null ? "" : error.getMessage().trim();
      if (message.startsWith("HTTP ")) return message;
      return message.isBlank() ? (error == null ? "I/O error" : error.getClass().getSimpleName()) : message;
   }

   private static String getString(JsonObject object, String key) {
      if (object == null || key == null || !object.has(key)) {
         return "";
      }

      JsonElement value = object.get(key);
      return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
   }

   private static double clamp(double value, double min, double max) {
      if (!Double.isFinite(value)) {
         return 0.0;
      }

      return Math.max(min, Math.min(max, value));
   }

   private static double wrapLongitude(double longitude) {
      if (!Double.isFinite(longitude)) {
         return 0.0;
      }

      double wrapped = longitude % 360.0;
      if (wrapped > 180.0) {
         wrapped -= 360.0;
      } else if (wrapped < -180.0) {
         wrapped += 360.0;
      }

      return wrapped;
   }

   private void checkCancelled(long token) {
      if (!this.requests.isCurrent(token)) {
         throw new CancellationException("Nominatim reverse-geocoding request cancelled");
      }
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }

}
