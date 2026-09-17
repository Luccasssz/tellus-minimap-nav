package com.yucareux.tellusminimap.world.data.source;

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

public final class AMapReverseGeocoder implements ReverseGeocoder {
   private static final String REVERSE_URL = "https://restapi.amap.com/v3/geocode/regeo?output=json&extensions=base&location=%s,%s&key=%s&radius=1000&language=%s";
   private static final double PI = Math.PI;
   private static final double A = 6378245.0;
   private static final double EE = 0.006693421622965943;
   private static final int CONNECT_TIMEOUT_MS = 5000;
   private static final int READ_TIMEOUT_MS = 9000;
   private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final Executor executor = DataAsyncScheduler.serialReverseGeocoding("amap-reverse");
   private final String apiKey;

   public AMapReverseGeocoder() {
      this(System.getProperty("tellusminimap.map.amapKey", System.getProperty("tellus.amap.key", "")));
   }

   public AMapReverseGeocoder(String apiKey) {
      this.apiKey = apiKey == null ? "" : apiKey.trim();
   }

   public boolean isConfigured() {
      return !this.apiKey.isBlank();
   }

   @Override
   public CompletableFuture<ReverseGeocoder.Result> reverse(double latitude, double longitude, Locale locale) {
      if (!this.isConfigured()) {
         return CompletableFuture.completedFuture(null);
      }

      double safeLatitude = clamp(latitude, -85.05112878, 85.05112878);
      double safeLongitude = wrapLongitude(longitude);
      Locale safeLocale = locale == null ? Locale.getDefault() : locale;
      long cancellationToken = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> this.query(safeLatitude, safeLongitude, safeLocale, cancellationToken), this.executor);
      } catch (RejectedExecutionException rejected) {
         return CompletableFuture.failedFuture(rejected);
      }
   }

   private ReverseGeocoder.Result query(double latitude, double longitude, Locale locale, long cancellationToken) {
      try {
         this.checkCancelled(cancellationToken);
         JsonElement element = this.request(latitude, longitude, locale, cancellationToken);
         if (!element.isJsonObject()) {
            return null;
         }

         JsonObject root = element.getAsJsonObject();
         if (!"1".equals(getString(root, "status"))) {
            String info = getString(root, "info");
            TellusMinimap.LOGGER.warn("AMap reverse geocoder rejected request: {}", info);
            return null;
         }

         JsonObject regeocode = root.has("regeocode") && root.get("regeocode").isJsonObject() ? root.getAsJsonObject("regeocode") : null;
         if (regeocode == null) {
            return null;
         }

         JsonObject component = regeocode.has("addressComponent") && regeocode.get("addressComponent").isJsonObject()
            ? regeocode.getAsJsonObject("addressComponent")
            : null;
         Map<String, String> address = new LinkedHashMap<>();
         if (component != null) {
            String province = getString(component, "province");
            String city = getStringOrFirstArray(component, "city");
            String district = getString(component, "district");
            put(address, "country", getString(component, "country"));
            put(address, "admin1", province);
            put(address, "admin2", city);
            put(address, "admin3", district);
            put(address, "state", province);
            put(address, "province", province);
            put(address, "city", city);
            put(address, "county", district);
            put(address, "district", district);
            put(address, "township", getStringOrFirstArray(component, "township"));
            put(address, "neighborhood", nestedName(component, "neighborhood"));
            put(address, "building", nestedName(component, "building"));
            put(address, "country_code", "cn");
         }

         String displayName = getString(regeocode, "formatted_address");
         return new ReverseGeocoder.Result("amap", displayName, "cn", address);
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (IOException exception) {
         this.checkCancelled(cancellationToken);
         TellusMinimap.LOGGER.warn("AMap reverse geocoder failed: {}", exception.getMessage());
         TellusMinimap.LOGGER.debug("AMap reverse geocoder failure details", exception);
      } catch (RuntimeException exception) {
         TellusMinimap.LOGGER.warn("AMap reverse geocoder returned an invalid response");
         TellusMinimap.LOGGER.debug("AMap reverse geocoder parse failure details", exception);
      }

      return null;
   }

   private JsonElement request(double latitude, double longitude, Locale locale, long cancellationToken) throws IOException {
      this.checkCancelled(cancellationToken);
      double[] gcj = wgs84ToGcj02(latitude, longitude);
      String language = locale != null && "zh".equalsIgnoreCase(locale.getLanguage()) ? "zh_cn" : "en";
      String key = URLEncoder.encode(this.apiKey, StandardCharsets.UTF_8);
      URI uri = URI.create(String.format(Locale.ROOT, REVERSE_URL, Double.toString(gcj[1]), Double.toString(gcj[0]), key, language));
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, cancellationToken, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; amap reverse geocoder)", Map.of("Accept", "application/json")
      );
      this.checkCancelled(cancellationToken);
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      return JsonParser.parseString(response.utf8());
   }

   private static void put(Map<String, String> map, String key, String value) {
      if (value != null && !value.isBlank()) {
         map.put(key, value.trim());
      }
   }

   private static String nestedName(JsonObject object, String key) {
      if (object == null || !object.has(key) || !object.get(key).isJsonObject()) {
         return "";
      }

      return getString(object.getAsJsonObject(key), "name");
   }

   private static String getStringOrFirstArray(JsonObject object, String key) {
      if (object == null || key == null || !object.has(key)) {
         return "";
      }

      JsonElement value = object.get(key);
      if (value == null) {
         return "";
      }

      if (value.isJsonPrimitive()) {
         return value.getAsString();
      }

      if (value.isJsonArray() && value.getAsJsonArray().size() > 0) {
         JsonElement first = value.getAsJsonArray().get(0);
         return first != null && first.isJsonPrimitive() ? first.getAsString() : "";
      }

      return "";
   }

   private static String getString(JsonObject object, String key) {
      if (object == null || key == null || !object.has(key)) {
         return "";
      }

      JsonElement value = object.get(key);
      return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
   }

   private static double[] wgs84ToGcj02(double latitude, double longitude) {
      if (outsideChina(latitude, longitude)) {
         return new double[]{latitude, longitude};
      }

      double dLat = transformLatitude(longitude - 105.0, latitude - 35.0);
      double dLon = transformLongitude(longitude - 105.0, latitude - 35.0);
      double radLat = latitude / 180.0 * PI;
      double magic = Math.sin(radLat);
      magic = 1.0 - EE * magic * magic;
      double sqrtMagic = Math.sqrt(magic);
      dLat = dLat * 180.0 / (A * (1.0 - EE) / (magic * sqrtMagic) * PI);
      dLon = dLon * 180.0 / (A / sqrtMagic * Math.cos(radLat) * PI);
      return new double[]{latitude + dLat, longitude + dLon};
   }

   private static boolean outsideChina(double latitude, double longitude) {
      return !Gcj02ServiceRegion.contains(latitude, longitude);
   }

   private static double transformLatitude(double x, double y) {
      double result = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
      result += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
      result += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0;
      result += (160.0 * Math.sin(y / 12.0 * PI) + 320.0 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0;
      return result;
   }

   private static double transformLongitude(double x, double y) {
      double result = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
      result += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
      result += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0;
      result += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0;
      return result;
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
         throw new CancellationException("AMap reverse-geocoding request cancelled");
      }
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }

}
