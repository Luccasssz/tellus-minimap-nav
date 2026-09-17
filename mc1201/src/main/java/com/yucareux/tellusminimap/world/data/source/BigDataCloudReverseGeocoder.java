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

/**
 * BigDataCloud compatibility implementation retained for parser regression fixtures and non-default compatibility use.
 * The request host and timeout budget intentionally match the phase3 path that was verified
 * in-game, while retaining the deeper administrative parser added later.
 *
 * <p>The important part here is {@code localityInfo.administrative}. BigDataCloud can return a
 * complete administrative chain (typically country -> state/province -> prefecture/county ->
 * city/district). Older Tellus builds stopped at the first level 6/7/8 entry, which frequently
 * threw away the deeper county/district/city entry. We now scan the whole array and keep three
 * stable administrative buckets. Mainland China stops at county/district level (OSM admin 6);
 * other countries may use deeper administrative city/district levels through admin 8.</p>
 */
public final class BigDataCloudReverseGeocoder implements ReverseGeocoder {
   private static final String SERVER_REVERSE_URL = "https://api-bdc.net/data/reverse-geocode?latitude=%s&longitude=%s&localityLanguage=%s";
   private static final int CONNECT_TIMEOUT_MS = 5000;
   private static final int READ_TIMEOUT_MS = 9000;
   private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final Executor executor = DataAsyncScheduler.serialReverseGeocoding("bigdatacloud-reverse");
   private final String apiKey;
   private volatile String lastFailure = "";

   /**
    * Compatibility constructor retained for parser/source compatibility only. Network lookups fail
    * closed without a key because Minecraft map/marker coordinates are not the device-location use
    * case permitted by BigDataCloud's no-key client endpoint.
    */
   public BigDataCloudReverseGeocoder() { this(""); }

   /** Server-side/arbitrary-coordinate mode used by Tellus when the player explicitly supplies a BigDataCloud key. */
   public BigDataCloudReverseGeocoder(String apiKey) { this.apiKey = apiKey == null ? "" : apiKey.trim(); }

   @Override
   public CompletableFuture<ReverseGeocoder.Result> reverse(double latitude, double longitude, Locale locale) {
      if (this.apiKey.isBlank()) {
         this.lastFailure = "API key required for arbitrary map coordinates";
         return CompletableFuture.completedFuture(null);
      }
      double safeLatitude = clamp(latitude, -85.05112878, 85.05112878);
      double safeLongitude = wrapLongitude(longitude);
      Locale safeLocale = locale == null ? Locale.getDefault() : locale;
      long cancellationToken = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> this.query(safeLatitude, safeLongitude, safeLocale, cancellationToken), this.executor);
      } catch (RejectedExecutionException rejected) {
         this.lastFailure = "executor busy";
         return CompletableFuture.completedFuture(null);
      }
   }

   private ReverseGeocoder.Result query(double latitude, double longitude, Locale locale, long cancellationToken) {
      try {
         this.checkCancelled(cancellationToken);
         JsonElement element = this.request(latitude, longitude, locale, cancellationToken);
         if (!element.isJsonObject()) { this.lastFailure = "invalid response"; return null; }
         ReverseGeocoder.Result result = parseResponse(element.getAsJsonObject());
         this.lastFailure = result == null ? "no useful result" : "";
         return result;
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (IOException exception) {
         this.checkCancelled(cancellationToken);
         this.lastFailure = compactError(exception);
         TellusMinimap.LOGGER.warn("BigDataCloud reverse geocoder failed: {}", this.lastFailure);
         TellusMinimap.LOGGER.debug("BigDataCloud reverse geocoder failure details", exception);
      } catch (RuntimeException exception) {
         this.lastFailure = "invalid response";
         TellusMinimap.LOGGER.warn("BigDataCloud reverse geocoder returned an invalid response");
         TellusMinimap.LOGGER.debug("BigDataCloud reverse geocoder parse failure details", exception);
      }
      return null;
   }

   /** Package-visible for deterministic parser regression tests without a network request. */
   static ReverseGeocoder.Result parseResponse(JsonObject root) {
      if (root == null) return null;

      String countryCode = getString(root, "countryCode");
      String countryName = getString(root, "countryName");
      String principalSubdivision = getString(root, "principalSubdivision");
      AdministrativeLevels levels = administrativeLevels(root, isMainlandChinaHierarchy(countryCode, countryName, principalSubdivision));
      String city = getString(root, "city");
      String locality = getString(root, "locality");
      String admin1 = firstNonBlank(levels.admin1(), principalSubdivision);
      String admin2 = levels.admin2();
      String admin3 = levels.admin3();

      // In many countries (notably the US) BDC exposes the municipality in `city` while the
      // administrative array stops at county. Treat that city as the stable lowest display tier,
      // but never do this for CN/TW/HK/MO where city belongs above county/district.
      if (!isEastAsian(countryCode) && admin3.isBlank() && !city.isBlank()
         && !same(city, admin2) && !same(city, admin1)) admin3 = city;
      if (isEastAsian(countryCode) && admin2.isBlank() && !same(city, admin1)) admin2 = city;

      Map<String, String> address = new LinkedHashMap<>();
      put(address, "country", countryName);
      put(address, "country_code", countryCode);

      // Explicit stable hierarchy. Normalizers consume these before provider-specific aliases.
      put(address, "admin1", admin1);
      put(address, "admin2", admin2);
      put(address, "admin3", admin3);

      // Backward-compatible aliases used elsewhere in the mod.
      put(address, "state", admin1);
      put(address, "province", admin1);
      put(address, "county", admin2);
      put(address, "district", admin3);
      put(address, "city", city);
      put(address, "locality", locality);

      String display = firstNonBlank(admin3, city, admin2, locality, admin1, principalSubdivision, countryName);
      return new ReverseGeocoder.Result("bigdatacloud", display, countryCode, address);
   }

   private JsonElement request(double latitude, double longitude, Locale locale, long cancellationToken) throws IOException {
      this.checkCancelled(cancellationToken);
      String languageCode = locale.getLanguage();
      if (languageCode == null || languageCode.isBlank()) languageCode = "en";
      String language = URLEncoder.encode(languageCode, StandardCharsets.UTF_8);
      if (this.apiKey.isBlank()) throw new IOException("BigDataCloud server API key required");
      URI uri = URI.create(String.format(Locale.ROOT, SERVER_REVERSE_URL, Double.toString(latitude), Double.toString(longitude), language));
      Map<String, String> headers = Map.of("Accept", "application/json", "x-bdc-key", this.apiKey);
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, cancellationToken, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; reverse geocoder)", headers
      );
      this.checkCancelled(cancellationToken);
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      return JsonParser.parseString(response.utf8());
   }

   /**
    * Read the entire administrative chain without assuming that OSM admin levels mean the same
    * thing in every country. Mainland China is special: OSM uses level 4 for province, 5 for
    * prefecture and 6 for county/district, while level 8 is township/subdistrict and must never
    * become the minimap's county-level label. BigDataCloud also exposes chinaAdminCode; when it is
    * present we prefer the official 2/4/6-digit division depth and ignore longer township/village
    * codes. Other countries retain the generic level-4/6/8 buckets used by the provider.
    */
   private static AdministrativeLevels administrativeLevels(JsonObject root, boolean mainlandChina) {
      if (!root.has("localityInfo") || !root.get("localityInfo").isJsonObject()) return AdministrativeLevels.EMPTY;
      JsonObject info = root.getAsJsonObject("localityInfo");
      if (!info.has("administrative") || !info.get("administrative").isJsonArray()) return AdministrativeLevels.EMPTY;

      String admin1 = "";
      String admin2 = "";
      String admin3 = "";
      int admin1Level = Integer.MIN_VALUE;
      int admin2Level = Integer.MIN_VALUE;
      int admin3Level = Integer.MIN_VALUE;

      for (JsonElement element : info.getAsJsonArray("administrative")) {
         if (element == null || !element.isJsonObject()) continue;
         JsonObject admin = element.getAsJsonObject();
         String name = getString(admin, "name").trim();
         int level = adminLevel(admin);
         if (name.isBlank()) continue;

         if (mainlandChina) {
            int chinaDepth = chinaAdministrativeDepth(getString(admin, "chinaAdminCode"));
            if (chinaDepth == 1) {
               admin1 = name; admin1Level = Math.max(admin1Level, level);
               continue;
            }
            if (chinaDepth == 2) {
               admin2 = name; admin2Level = Math.max(admin2Level, level);
               continue;
            }
            if (chinaDepth == 3) {
               admin3 = name; admin3Level = Math.max(admin3Level, level);
               continue;
            }
            if (chinaDepth > 3) continue; // township/village codes are intentionally below HUD precision

            // Fallback for BDC rows where chinaAdminCode is absent. These are the documented OSM
            // levels for mainland China and deliberately exclude level 7/8 special/township areas.
            if (level == 4 && level >= admin1Level) { admin1 = name; admin1Level = level; }
            else if (level == 5 && level >= admin2Level) { admin2 = name; admin2Level = level; }
            else if (level == 6 && level >= admin3Level) { admin3 = name; admin3Level = level; }
            continue;
         }

         if (level < 3 || level > 8) continue;
         if (level <= 4 && level >= admin1Level) {
            admin1 = name; admin1Level = level;
         } else if (level <= 6 && level >= admin2Level) {
            admin2 = name; admin2Level = level;
         } else if (level <= 8 && level >= admin3Level) {
            admin3 = name; admin3Level = level;
         }
      }

      return new AdministrativeLevels(admin1, admin2, admin3);
   }

   private static boolean isMainlandChinaHierarchy(String countryCode, String countryName, String principalSubdivision) {
      // A provider can occasionally emit coarse CN metadata for Taiwan/Hong Kong/Macau. A clear
      // regional top-level label wins before mainland China's 4/5/6 hierarchy is applied.
      String region = principalSubdivision == null ? "" : principalSubdivision.trim().toLowerCase(Locale.ROOT);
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

   /** 1 province, 2 prefecture, 3 county/district, 4+ below county; 0 unknown. */
   private static int chinaAdministrativeDepth(String rawCode) {
      if (rawCode == null || rawCode.isBlank()) return 0;
      String digits = rawCode.replaceAll("[^0-9]", "");
      if (digits.length() <= 2 && !digits.isBlank()) return 1;
      if (digits.length() <= 4) return 2;
      if (digits.length() <= 6) return 3;
      return 4;
   }

   private static int adminLevel(JsonObject admin) {
      String raw = getString(admin, "adminLevel").trim();
      if (raw.isBlank()) return Integer.MIN_VALUE;
      try {
         if (raw.endsWith(".0")) raw = raw.substring(0, raw.length() - 2);
         return Integer.parseInt(raw);
      } catch (NumberFormatException ignored) {
         return Integer.MIN_VALUE;
      }
   }

   private static boolean isEastAsian(String countryCode) {
      String code = countryCode == null ? "" : countryCode.trim().toLowerCase(Locale.ROOT);
      return code.equals("cn") || code.equals("tw") || code.equals("hk") || code.equals("mo");
   }

   private static boolean same(String a, String b) {
      return a != null && b != null && !a.isBlank() && a.trim().equalsIgnoreCase(b.trim());
   }

   public String lastFailure() { return this.lastFailure; }
   void clearFailure() { this.lastFailure = ""; }

   private static String compactError(Throwable error) {
      String name = error == null ? "I/O error" : error.getClass().getSimpleName();
      String message = error == null || error.getMessage() == null ? "" : error.getMessage().trim();
      if (message.startsWith("HTTP ")) return message;
      return message.isBlank() ? name : name + ": " + message;
   }

   private static void put(Map<String, String> map, String key, String value) {
      if (value != null && !value.isBlank()) map.put(key, value.trim());
   }

   private static String firstNonBlank(String... values) {
      for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }

   private static String getString(JsonObject object, String key) {
      if (object == null || key == null || !object.has(key)) return "";
      JsonElement value = object.get(key);
      return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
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
      if (!this.requests.isCurrent(token)) throw new CancellationException("BigDataCloud reverse-geocoding request cancelled");
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }

   private record AdministrativeLevels(String admin1, String admin2, String admin3) {
      private static final AdministrativeLevels EMPTY = new AdministrativeLevels("", "", "");
   }
}
