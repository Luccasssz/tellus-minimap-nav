package com.yucareux.tellusminimap.client.geo;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.config.GeocodingMode;
import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import com.yucareux.tellusminimap.diagnostics.DataSourceOutcome;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import com.yucareux.tellusminimap.world.data.source.AMapReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.BigDataCloudReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.GeoapifyReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.CompositeReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.ReverseGeocoder;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Optional user reverse-geocoding endpoint in front of the zero-configuration default source chain.
 *
 * <p>The custom endpoint is completely separate from Atlas/encyclopedia settings. If no custom
 * endpoint is configured, or if it returns no usable place, the request immediately falls back to
 * the default automatic geocoder chain.</p>
 *
 * <p>Accepted endpoint contract: HTTPS URL receiving {@code lat}, {@code lon}, and {@code lang}
 * query parameters (or the same {@code {lat}}, {@code {lon}}, {@code {lang}} placeholders in the
 * configured URL). JSON may contain {@code country/countryName},
 * {@code country_code/countryCode}, {@code state/admin1/principalSubdivision},
 * {@code city/admin2}, {@code district/admin3/county}, {@code locality}, and
 * {@code display_name/displayName}.</p>
 */
final class GatewayFirstReverseGeocoder implements ReverseGeocoder {
   private static final int MAX_RESPONSE_BYTES = 512 * 1024;
   private final CompositeReverseGeocoder fallback = new CompositeReverseGeocoder();
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor = DataAsyncScheduler.serialReverseGeocoding("custom-reverse-geocode");
   private final AtomicReference<AMapReverseGeocoder> activeAmap = new AtomicReference<>();
   private final AtomicReference<BigDataCloudReverseGeocoder> activeBigDataCloud = new AtomicReference<>();
   private final AtomicReference<GeoapifyReverseGeocoder> activeGeoapify = new AtomicReference<>();
   private final AtlasGatewayReverseGeocoder atlasGateway = new AtlasGatewayReverseGeocoder();

   @Override
   public CompletableFuture<Result> reverse(double latitude, double longitude, Locale locale) {
      return this.reverseProgressive(latitude, longitude, locale, result -> {});
   }

   /**
    * Keep the fast default online result as the immediate HUD baseline, then let the phase40
    * custom/AMap + Photon/Nominatim logic refine that baseline. The baseline callback never owns
    * final accuracy; callers should only replace it when a newer result is for the same location
    * and has equal-or-better administrative quality.
    */
   CompletableFuture<Result> reverseProgressive(
      double latitude, double longitude, Locale locale, Consumer<Result> onFastResult
   ) {
      GeocodingMode mode = ClientConfig.configuredGeocodingMode();
      boolean enhancements = mode == GeocodingMode.AUTO_FAST;
      boolean publicEnabled = ClientConfig.geocodingSourceEnabled("public");
      String endpoint = enhancements && ClientConfig.geocodingSourceEnabled("custom") ? ClientConfig.configuredReverseGeocodeEndpoint() : "";
      String amapKey = enhancements && ClientConfig.geocodingSourceEnabled("amap") ? ClientConfig.configuredAMapWebKey() : "";
      String bigDataCloudKey = enhancements && ClientConfig.geocodingSourceEnabled("bigdatacloud") ? ClientConfig.configuredBigDataCloudKey() : "";
      String geoapifyKey = enhancements && ClientConfig.geocodingSourceEnabled("geoapify") ? ClientConfig.configuredGeoapifyKey() : "";
      boolean useAmap = !amapKey.isBlank() && CoordinateAdapters.isInsideChina(latitude, longitude);
      boolean chineseLocale = locale != null && locale.getLanguage().toLowerCase(Locale.ROOT).startsWith("zh");
      AtomicBoolean fallbackUsed = new AtomicBoolean(false);
      AtomicBoolean finished = new AtomicBoolean(false);
      Consumer<Result> progressive = result -> {
         if (finished.get() || !isUseful(result) || onFastResult == null) return;
         try {
            onFastResult.accept(result);
         } catch (RuntimeException ignored) {
            // HUD progress reporting is best-effort and must not terminate reverse geocoding.
         }
      };

      // Start the default online chain immediately. Optional custom/AMap sources get a short
      // preference window, but a dead custom endpoint can never delay the start of Photon/Nominatim.
      CompletableFuture<Result> fallbackFuture = publicEnabled
         ? this.fallback.reverse(latitude, longitude, locale, progressive).exceptionally(error -> null)
         : CompletableFuture.completedFuture(null);
      CompletableFuture<Result> customFuture = endpoint.isBlank()
         ? CompletableFuture.completedFuture(null)
         : this.custom(endpoint, latitude, longitude, locale)
            .completeOnTimeout(null, 1200L, TimeUnit.MILLISECONDS)
            .exceptionally(error -> null);

      CompletableFuture<Result> amapFuture;
      if (useAmap) {
         AMapReverseGeocoder amap = new AMapReverseGeocoder(amapKey);
         this.activeAmap.set(amap);
         amapFuture = amap.reverse(latitude, longitude, locale)
            .completeOnTimeout(null, 1800L, TimeUnit.MILLISECONDS)
            .exceptionally(error -> null)
            .whenComplete((value, error) -> {
               if (value == null) amap.cancelActiveRequests();
               this.activeAmap.compareAndSet(amap, null);
            });
      } else {
         amapFuture = CompletableFuture.completedFuture(null);
      }

      CompletableFuture<Result> bigDataCloudFuture;
      if (!bigDataCloudKey.isBlank()) {
         BigDataCloudReverseGeocoder bdc = new BigDataCloudReverseGeocoder(bigDataCloudKey);
         this.activeBigDataCloud.set(bdc);
         bigDataCloudFuture = bdc.reverse(latitude, longitude, locale)
            .completeOnTimeout(null, 1450L, TimeUnit.MILLISECONDS)
            .exceptionally(error -> null)
            .whenComplete((value, error) -> {
               if (value == null) bdc.cancelActiveRequests();
               this.activeBigDataCloud.compareAndSet(bdc, null);
            });
      } else {
         bigDataCloudFuture = CompletableFuture.completedFuture(null);
      }

      CompletableFuture<Result> geoapifyFuture;
      if (!geoapifyKey.isBlank()) {
         GeoapifyReverseGeocoder geoapify = new GeoapifyReverseGeocoder(geoapifyKey);
         this.activeGeoapify.set(geoapify);
         geoapifyFuture = geoapify.reverse(latitude, longitude, locale)
            .completeOnTimeout(null, 1550L, TimeUnit.MILLISECONDS)
            .exceptionally(error -> null)
            .whenComplete((value, error) -> {
               if (value == null) geoapify.cancelActiveRequests();
               this.activeGeoapify.compareAndSet(geoapify, null);
            });
      } else {
         geoapifyFuture = CompletableFuture.completedFuture(null);
      }

      CompletableFuture<Result> atlasFuture = enhancements && ClientConfig.geocodingSourceEnabled("atlas") && this.atlasGateway.isConfigured()
         ? this.atlasGateway.reverse(latitude, longitude, locale)
            .completeOnTimeout(null, 1800L, TimeUnit.MILLISECONDS)
            .exceptionally(error -> null)
         : CompletableFuture.completedFuture(null);

      customFuture.thenAccept(progressive);
      bigDataCloudFuture.thenAccept(progressive);
      geoapifyFuture.thenAccept(progressive);
      // AMap place text is Chinese-first. In non-Chinese Minecraft languages do not flash its
      // labels into the HUD while a localized Photon/Nominatim/Atlas result is still in flight.
      if (chineseLocale) amapFuture.thenAccept(progressive);
      atlasFuture.thenAccept(progressive);

      CompletableFuture<Result> preferred = customFuture
         .thenCombine(bigDataCloudFuture, CompositeReverseGeocoder::deeper)
         .thenCombine(geoapifyFuture, CompositeReverseGeocoder::deeper)
         .thenCombine(amapFuture, CompositeReverseGeocoder::deeper)
         .thenCombine(atlasFuture, CompositeReverseGeocoder::deeper);

      DataSourceDiagnostics.Span span = DataSourceDiagnostics.get().start(
         DataSourceKind.REVERSE_GEOCODING, "reverse", "location"
      );

      return preferred.thenCompose(result -> {
         if (CompositeReverseGeocoder.administrativeDepth(result) >= 3
            && displayLanguageCompatible(result, chineseLocale)) {
            // A configured localized operator/custom source (or AMap for Chinese UI) already gave
            // the requested stable tier. Avoid redundant public Photon/Nominatim work in that case.
            this.fallback.cancelActiveRequests();
            return CompletableFuture.completedFuture(result);
         }
         fallbackUsed.set(true);
         return fallbackFuture.thenApply(fallbackResult -> mergeForDisplayLanguage(result, fallbackResult, chineseLocale));
      }).whenComplete((result, error) -> {
         finished.set(true);
         if (error != null) {
            if (isCancellation(error)) span.finish(DataSourceOutcome.CANCELLED, error, "reverse geocoding cancelled");
            else span.finish(DataSourceOutcome.FAILED, error, error.getMessage());
         } else if (!isUseful(result)) {
            String detail = fallbackUsed.get() ? this.fallback.diagnosticDetail() : "";
            span.finish(DataSourceOutcome.UNAVAILABLE, null, detail.isBlank()
               ? "No reverse-geocoding provider returned a useful place name"
               : detail);
         } else {
            String detail = fallbackUsed.get() ? this.fallback.diagnosticDetail() : "";
            String base = "mode=" + mode.name().toLowerCase(Locale.ROOT) + "; provider=" + result.provider() + "; depth=" + CompositeReverseGeocoder.administrativeDepth(result);
            span.success(detail.isBlank() ? base : base + "; " + detail);
         }
      });
   }

   private CompletableFuture<Result> custom(String endpoint, double latitude, double longitude, Locale locale) {
      long token = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(
            () -> this.query(endpoint, latitude, longitude, locale, token), this.executor
         ).handle((result, error) -> {
            if (error != null && isCancellation(error)) throw new java.util.concurrent.CompletionException(error);
            return error == null ? result : null;
         });
      } catch (RejectedExecutionException busy) {
         return CompletableFuture.completedFuture(null);
      }
   }

   private Result query(String endpoint, double latitude, double longitude, Locale locale, long token) {
      try {
         if (!this.requests.isCurrent(token)) throw new CancellationException("custom reverse request cancelled");
         URI uri = requestUri(endpoint, latitude, longitude, locale);
         if (!"https".equalsIgnoreCase(uri.getScheme())) return null;
         DataHttpTransport.Response response = DataHttpTransport.get(
            uri, this.requests, token, 2500, 4500, MAX_RESPONSE_BYTES,
            "TellusMinimap/0.0.1 (custom reverse geocoder)", Map.of("Accept", "application/json")
         );
         if (response.status() != 200) return null;
         JsonElement parsed = JsonParser.parseString(response.utf8());
         if (!parsed.isJsonObject()) return null;
         return fromJson(parsed.getAsJsonObject());
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (Exception ignored) {
         return null;
      }
   }

   private static URI requestUri(String endpoint, double latitude, double longitude, Locale locale) {
      String lat = String.format(Locale.ROOT, "%.6f", latitude);
      String lon = String.format(Locale.ROOT, "%.6f", longitude);
      String lang = locale == null ? "en" : locale.toLanguageTag();
      String value = endpoint.trim();
      if (value.contains("{lat}") || value.contains("{lon}") || value.contains("{lang}")) {
         value = value.replace("{lat}", enc(lat)).replace("{lon}", enc(lon)).replace("{lang}", enc(lang));
      } else {
         value += (value.contains("?") ? "&" : "?")
            + "lat=" + enc(lat) + "&lon=" + enc(lon) + "&lang=" + enc(lang);
      }
      return URI.create(value);
   }

   private static Result fromJson(JsonObject root) {
      Map<String, String> address = new LinkedHashMap<>();
      String countryCode = strFirst(root, "country_code", "countryCode");
      String countryName = strFirst(root, "country", "countryName");
      String rawAdmin1 = strFirst(root, "admin1", "principalSubdivision", "state", "province", "region");
      String[] admin = administrativeLevels(root, isMainlandChinaHierarchy(countryCode, countryName, rawAdmin1));
      String admin1 = firstNonBlank(admin[0], rawAdmin1);
      String admin2 = admin[1];
      String admin3 = admin[2];
      String city = strFirst(root, "city", "town", "municipality");
      String county = strFirst(root, "county", "state_district", "prefecture");
      String district = strFirst(root, "district", "city_district", "borough");
      String localAdmin = strFirst(root, "localadmin");
      boolean eastAsian = isEastAsianHierarchy(countryCode, countryName, admin1);
      if (admin2.isBlank() && admin3.isBlank() && eastAsian) {
         admin2 = !same(city, admin1) ? city : "";
         admin3 = firstNonBlank(district, county);
      } else {
         if (admin2.isBlank()) admin2 = county;
         if (admin2.isBlank() && !same(city, admin1)) admin2 = city;
         if (admin3.isBlank()) admin3 = firstNonBlank(district, eastAsian ? "" : localAdmin);
         if (admin3.isBlank() && !same(city, admin2) && !same(city, admin1)) admin3 = city;
      }

      put(address, "country", countryName);
      put(address, "country_code", strFirst(root, "country_code", "countryCode"));
      put(address, "admin1", admin1);
      put(address, "admin2", admin2);
      put(address, "admin3", admin3);
      put(address, "state", admin1);
      put(address, "province", admin1);
      put(address, "city", city);
      put(address, "county", admin2);
      put(address, "district", admin3);
      put(address, "locality", strFirst(root, "locality", "neighbourhood", "suburb", "village", "localadmin"));
      if (eastAsian) put(address, "town", firstNonBlank(strFirst(root, "town", "township"), localAdmin));
      String display = firstNonBlank(admin3, city, admin2, admin1,
         strFirst(root, "display_name", "displayName", "display", "locality"),
         strFirst(root, "country", "countryName"));
      Result result = new Result("custom", display, countryCode, address);
      return isUseful(result) ? result : null;
   }

   /** Understand BigDataCloud-compatible custom endpoints without misclassifying Chinese townships. */
   private static String[] administrativeLevels(JsonObject root, boolean mainlandChina) {
      String admin1 = "", admin2 = "", admin3 = "";
      int l1 = Integer.MIN_VALUE, l2 = Integer.MIN_VALUE, l3 = Integer.MIN_VALUE;
      try {
         JsonObject info = root.getAsJsonObject("localityInfo");
         JsonArray values = info == null ? null : info.getAsJsonArray("administrative");
         if (values == null) return new String[]{admin1, admin2, admin3};
         for (JsonElement element : values) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            String name = strFirst(row, "name");
            int level = intValue(row, "adminLevel", Integer.MIN_VALUE);
            if (name.isBlank()) continue;

            if (mainlandChina) {
               int chinaDepth = chinaAdministrativeDepth(strFirst(row, "chinaAdminCode"));
               if (chinaDepth == 1) { admin1 = name; l1 = Math.max(l1, level); continue; }
               if (chinaDepth == 2) { admin2 = name; l2 = Math.max(l2, level); continue; }
               if (chinaDepth == 3) { admin3 = name; l3 = Math.max(l3, level); continue; }
               if (chinaDepth > 3) continue;
               if (level == 4 && level >= l1) { admin1 = name; l1 = level; }
               else if (level == 5 && level >= l2) { admin2 = name; l2 = level; }
               else if (level == 6 && level >= l3) { admin3 = name; l3 = level; }
               continue;
            }

            if (level < 3 || level > 8) continue;
            if (level <= 4 && level >= l1) { admin1 = name; l1 = level; }
            else if (level <= 6 && level >= l2) { admin2 = name; l2 = level; }
            else if (level <= 8 && level >= l3) { admin3 = name; l3 = level; }
         }
      } catch (RuntimeException ignored) {}
      return new String[]{admin1, admin2, admin3};
   }

   private static int chinaAdministrativeDepth(String rawCode) {
      if (rawCode == null || rawCode.isBlank()) return 0;
      String digits = rawCode.replaceAll("[^0-9]", "");
      if (digits.length() <= 2 && !digits.isBlank()) return 1;
      if (digits.length() <= 4) return 2;
      if (digits.length() <= 6) return 3;
      return 4;
   }

   private static boolean isUseful(Result result) {
      if (result == null) return false;
      if (result.displayName() != null && !result.displayName().isBlank()) return true;
      if (result.address() == null) return false;
      for (String value : result.address().values()) {
         if (value != null && !value.isBlank()) return true;
      }
      return false;
   }

   /**
    * AMap remains a precision source in China, but non-Chinese Minecraft languages should let a
    * localized online provider own display text. Missing hierarchy fields are still filled from
    * AMap, so this changes language ownership without weakening geographic precision or the
    * existing political-name normalization performed by AddressNormalizer/GeoContext.
    */
   private static Result mergeForDisplayLanguage(Result preferred, Result fallback, boolean chineseLocale) {
      if (!chineseLocale && isAmapOwned(preferred) && isLocalizedOnline(fallback)) {
         return CompositeReverseGeocoder.mergeMissing(fallback, preferred);
      }
      return CompositeReverseGeocoder.deeper(preferred, fallback);
   }

   private static boolean displayLanguageCompatible(Result result, boolean chineseLocale) {
      return chineseLocale || !isAmapOwned(result);
   }

   private static boolean isAmapOwned(Result result) {
      if (result == null || result.provider() == null) return false;
      return result.provider().toLowerCase(Locale.ROOT).contains("amap");
   }

   private static boolean isLocalizedOnline(Result result) {
      return isUseful(result) && result.provider() != null && !result.provider().isBlank();
   }

   private static boolean isCancellation(Throwable error) {
      Throwable current = error;
      while (current != null) {
         if (current instanceof CancellationException) return true;
         current = current.getCause();
      }
      return false;
   }

   private static void put(Map<String, String> map, String key, String value) {
      if (value != null && !value.isBlank()) map.put(key, value.trim());
   }

   private static String strFirst(JsonObject root, String... keys) {
      for (String key : keys) {
         try {
            if (root.has(key) && !root.get(key).isJsonNull() && root.get(key).isJsonPrimitive()) {
               String value = root.get(key).getAsString().trim();
               if (!value.isBlank()) return value;
            }
         } catch (RuntimeException ignored) {}
      }
      return "";
   }

   private static int intValue(JsonObject root, String key, int fallback) {
      try {
         if (root != null && root.has(key) && !root.get(key).isJsonNull()) {
            String raw = root.get(key).getAsString().trim();
            if (raw.endsWith(".0")) raw = raw.substring(0, raw.length() - 2);
            return Integer.parseInt(raw);
         }
      } catch (RuntimeException ignored) {}
      return fallback;
   }

   private static String firstNonBlank(String... values) {
      for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }

   private static boolean isMainlandChinaHierarchy(String countryCode, String countryName, String rawAdmin1) {
      // Some third-party endpoints incorrectly report TW/HK/MO with countryCode=CN. A clear
      // top-level regional name must win before we apply mainland China's 4/5/6 OSM hierarchy.
      String region = rawAdmin1 == null ? "" : rawAdmin1.trim().toLowerCase(Locale.ROOT);
      if (region.contains("台湾") || region.contains("臺灣") || region.contains("taiwan")
         || region.contains("香港") || region.contains("hong kong")
         || region.contains("澳门") || region.contains("澳門") || region.contains("macao") || region.contains("macau")) return false;

      String code = countryCode == null ? "" : countryCode.trim().toLowerCase(Locale.ROOT);
      if (code.equals("tw") || code.equals("hk") || code.equals("mo") || code.equals("mac")) return false;
      if (code.equals("cn")) return true;
      if (!code.isBlank()) return false;
      String text = countryName == null ? "" : countryName.trim().toLowerCase(Locale.ROOT);
      return text.equals("中国") || text.equals("中國") || text.equals("中华人民共和国")
         || text.equals("中華人民共和國") || text.equals("china")
         || text.equals("people's republic of china") || text.equals("peoples republic of china") || text.equals("prc");
   }

   private static boolean isEastAsianHierarchy(String countryCode, String countryName, String admin1) {
      String code = countryCode == null ? "" : countryCode.trim().toLowerCase(Locale.ROOT);
      if (code.equals("cn") || code.equals("tw") || code.equals("hk") || code.equals("mo") || code.equals("mac")) return true;
      String text = ((countryName == null ? "" : countryName) + " " + (admin1 == null ? "" : admin1)).toLowerCase(Locale.ROOT);
      return text.contains("中国") || text.contains("中國") || text.contains("china")
         || text.contains("台湾") || text.contains("臺灣") || text.contains("taiwan")
         || text.contains("香港") || text.contains("hong kong")
         || text.contains("澳门") || text.contains("澳門") || text.contains("macao") || text.contains("macau");
   }

   private static boolean same(String a, String b) {
      return a != null && b != null && !a.isBlank() && a.trim().equalsIgnoreCase(b.trim());
   }

   private static String enc(String value) {
      return URLEncoder.encode(value, StandardCharsets.UTF_8);
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
      this.atlasGateway.cancelActiveRequests();
      AMapReverseGeocoder amap = this.activeAmap.getAndSet(null);
      if (amap != null) amap.cancelActiveRequests();
      BigDataCloudReverseGeocoder bdc = this.activeBigDataCloud.getAndSet(null);
      if (bdc != null) bdc.cancelActiveRequests();
      GeoapifyReverseGeocoder geoapify = this.activeGeoapify.getAndSet(null);
      if (geoapify != null) geoapify.cancelActiveRequests();
      this.fallback.cancelActiveRequests();
   }
}
