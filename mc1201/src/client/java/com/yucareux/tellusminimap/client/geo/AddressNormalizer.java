package com.yucareux.tellusminimap.client.geo;

import com.yucareux.tellusminimap.world.data.source.ReverseGeocoder;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Converts provider output into one stable administrative hierarchy for the minimap.
 *
 * <p>The minimap deliberately prefers administrative divisions over neighbourhood/street labels.
 * The deepest displayed tier is therefore roughly county/district/city level. Provider-specific
 * parsers stop at the appropriate local administrative tier (for example mainland China at county
 * level rather than township/subdistrict).</p>
 */
public final class AddressNormalizer {
   public AddressLabel normalize(ReverseGeocoder.Result result, double latitude, double longitude) {
      if (result == null) return AddressLabel.empty();

      Map<String, String> address = result.address();
      if (address == null || address.isEmpty()) return fallback(result);

      String countryCode = value(result.countryCode()).toLowerCase(Locale.ROOT);
      AddressLabel normalized;
      if (isTaiwanResult(countryCode, address)) normalized = normalizeTaiwan(result, address);
      else if (isHongKongResult(countryCode, address)) normalized = normalizeSpecialRegion(result, address, "香港");
      else if (isMacauResult(countryCode, address)) normalized = normalizeSpecialRegion(result, address, "澳门");
      else if ("cn".equals(countryCode)) normalized = normalizeChina(result, address);
      else normalized = normalizeGeneric(result, address);

      // Some Nominatim/third-party responses contain useful display_name text but only provider-
      // specific address keys. Never turn that valid human-readable place into an empty HUD card.
      return normalized.hasAddress() ? normalized : fallback(result);
   }

   /** Preserve provider-localized regional names while keeping county/district depth. */
   private static AddressLabel normalizeTaiwan(ReverseGeocoder.Result result, Map<String, String> address) {
      String country = first(address, "country");
      String level1 = first(address, "admin1", "state", "province", "region");
      if (country.isBlank() && isTaiwanTopAlias(level1)) { country = level1; level1 = ""; }
      // The top-level display region of Taiwan is always the normalized local name. Providers may
      // report `Taiwan`, a redundant `Taiwan Province`, or a coarse `China` when country codes lag
      // behind the actual subdivision; none of those forms should leak into the HUD or breadcrumb.
      if (isTaiwanTopAlias(country) || isChinaTopAlias(country) || country.isBlank()) country = "台湾";
      if (sameName(level1, country) || isChinaTopAlias(level1) || isTaiwanTopAlias(level1)) level1 = "";
      String level2 = first(address, "admin2", "county", "city", "municipality", "state_district");
      if (isTaiwanTopAlias(level2) || sameName(level2, country)) level2 = "";
      String level3 = first(address, "admin3", "district", "city_district", "borough", "localadmin");
      if (isTaiwanTopAlias(level3) || sameName(level3, level2)) level3 = "";
      return compact(country, level1, level2, level3, result);
   }

   /** Preserve provider-localized Hong Kong/Macau labels and prefer district-like depth. */
   private static AddressLabel normalizeSpecialRegion(
      ReverseGeocoder.Result result, Map<String, String> address, String regionKey
   ) {
      String country = first(address, "country");
      String level1 = first(address, "admin1", "state", "province", "region");
      if (country.isBlank() && sameRegionAlias(level1, regionKey)) { country = level1; level1 = ""; }
      // Hong Kong/Macau are displayed as their own top-level region names, matching the atlas
      // context normalizer; a provider `China`/blank country must not replace the local region name.
      if (country.isBlank() || isChinaTopAlias(country) || sameRegionAlias(country, regionKey)) country = regionKey;
      if (sameName(level1, country) || isChinaTopAlias(level1) || sameRegionAlias(level1, regionKey)) level1 = "";
      String level2 = first(address, "admin2", "county", "city", "municipality", "state_district");
      if (sameName(level2, country) || sameRegionAlias(level2, regionKey)) level2 = "";
      String level3 = first(address, "admin3", "district", "city_district", "borough", "localadmin");
      if (sameName(level3, level2) || sameRegionAlias(level3, regionKey)) level3 = "";
      return compact(country, level1, level2, level3, result);
   }

   private static AddressLabel normalizeChina(ReverseGeocoder.Result result, Map<String, String> address) {
      String country = first(address, "country");
      String province = first(address, "admin1", "province", "state", "region");
      String city = first(address, "admin2", "city", "prefecture", "municipality", "state_district");
      // Mainland China ADMIN3 is county/district-like. `localadmin` is commonly a township or
      // subdistrict/street-office and must not be promoted into the county/district HUD slot.
      String district = first(address, "admin3", "county", "district", "city_district", "borough");
      if (city.isBlank() && isDirectControlledMunicipality(province)) city = province;
      return compact(country, province, city, district, result);
   }

   /**
    * Generic global rule: use explicit admin1/admin2/admin3 first. Provider city is allowed as the
    * deepest fallback because in many countries the level-8 administrative unit is the city itself;
    * locality/suburb/neighbourhood are intentionally excluded from the minimap label.
    */
   private static AddressLabel normalizeGeneric(ReverseGeocoder.Result result, Map<String, String> address) {
      String country = first(address, "country");
      String level1 = first(address, "admin1", "state", "province", "region");
      String level2 = first(address, "admin2", "county", "state_district", "prefecture", "municipality");
      if (level2.isBlank()) level2 = first(address, "city", "town");
      String level3 = first(address, "admin3", "district", "city_district", "borough", "localadmin");
      if (level3.isBlank()) {
         String locality = first(address, "city", "municipality", "town", "village", "hamlet", "locality");
         if (!sameName(locality, level2) && !sameName(locality, level1) && !sameName(locality, country)) level3 = locality;
      }
      return compact(country, level1, level2, level3, result);
   }

   private static AddressLabel compact(
      String country, String level1, String level2, String level3, ReverseGeocoder.Result result
   ) {
      country = value(country);
      level1 = value(level1);
      level2 = value(level2);
      level3 = value(level3);

      if (sameName(level1, country)) level1 = "";
      if (sameName(level2, level1) || sameName(level2, country)) level2 = "";
      if (sameName(level3, level2) || sameName(level3, level1) || sameName(level3, country)) level3 = "";
      return new AddressLabel(country, level1, level2, level3, "", result.provider(), false);
   }

   private static AddressLabel fallback(ReverseGeocoder.Result result) {
      String display = value(result.displayName());
      return display.isBlank()
         ? AddressLabel.empty()
         : new AddressLabel("", "", "", "", display, result.provider(), false);
   }

   private static boolean isTaiwanResult(String countryCode, Map<String, String> address) {
      if ("tw".equalsIgnoreCase(countryCode)) return true;
      String country = first(address, "country");
      String state = first(address, "admin1", "state", "province", "region");
      return isTaiwanTopAlias(country) || isTaiwanTopAlias(state);
   }

   private static boolean isHongKongResult(String countryCode, Map<String, String> address) {
      if ("hk".equalsIgnoreCase(countryCode)) return true;
      return sameRegionAlias(first(address, "country"), "香港")
         || sameRegionAlias(first(address, "admin1", "state", "province", "region"), "香港");
   }

   private static boolean isMacauResult(String countryCode, Map<String, String> address) {
      if ("mo".equalsIgnoreCase(countryCode) || "mac".equalsIgnoreCase(countryCode)) return true;
      return sameRegionAlias(first(address, "country"), "澳门")
         || sameRegionAlias(first(address, "admin1", "state", "province", "region"), "澳门");
   }

   private static boolean sameRegionAlias(String text, String canonical) {
      String raw = AddressLabel.normalizePoliticalDisplayText(value(text));
      if (raw.isBlank()) return false;
      String folded = raw.toLowerCase(Locale.ROOT);
      if ("香港".equals(canonical)) {
         return raw.equals("香港") || raw.equals("香港特别行政区") || raw.equals("香港特別行政區")
            || folded.equals("hong kong") || folded.equals("hong kong sar") || folded.equals("hong kong s.a.r.")
            || folded.equals("hong kong, china") || folded.equals("hong kong (china)")
            || folded.equals("hong kong sar china") || folded.equals("hong kong s.a.r., china");
      }
      if ("澳门".equals(canonical)) {
         return raw.equals("澳门") || raw.equals("澳門") || raw.equals("澳门特别行政区") || raw.equals("澳門特別行政區")
            || folded.equals("macao") || folded.equals("macau") || folded.equals("macao sar") || folded.equals("macau sar")
            || folded.equals("macao, china") || folded.equals("macau, china")
            || folded.equals("macao (china)") || folded.equals("macau (china)");
      }
      return false;
   }

   private static boolean isTaiwanTopAlias(String text) {
      String raw = AddressLabel.normalizePoliticalDisplayText(value(text));
      if (raw.isBlank()) return false;
      String folded = raw.toLowerCase(Locale.ROOT);
      return raw.equals("台湾") || raw.equals("臺灣") || raw.equals("台湾省") || raw.equals("臺灣省")
         || folded.equals("taiwan") || folded.equals("taiwan province")
         || folded.equals("province of taiwan") || folded.equals("republic of china")
         || folded.equals("republic of china (taiwan)") || folded.equals("taiwan (republic of china)")
         || folded.equals("china, taiwan") || folded.equals("taiwan, china")
         || folded.equals("taiwan (china)") || folded.equals("province of china, taiwan");
   }

   private static boolean isChinaTopAlias(String text) {
      String normalized = value(text).toLowerCase(Locale.ROOT);
      return normalized.equals("中国") || normalized.equals("中國")
         || normalized.equals("中华人民共和国") || normalized.equals("中華人民共和國")
         || normalized.equals("china") || normalized.equals("people's republic of china")
         || normalized.equals("peoples republic of china") || normalized.equals("prc");
   }

   private static String first(Map<String, String> address, String... keys) {
      for (String key : keys) {
         String value = value(address.get(key));
         if (!value.isBlank()) return value;
      }
      return "";
   }

   private static String value(String text) {
      return Objects.toString(text, "").trim();
   }

   private static boolean sameName(String a, String b) {
      String left = AddressLabel.normalizePoliticalDisplayText(value(a));
      String right = AddressLabel.normalizePoliticalDisplayText(value(b));
      return !left.isBlank() && left.equalsIgnoreCase(right);
   }

   private static boolean isDirectControlledMunicipality(String province) {
      return "北京市".equals(province)
         || "上海市".equals(province)
         || "天津市".equals(province)
         || "重庆市".equals(province)
         || "Beijing".equalsIgnoreCase(province)
         || "Shanghai".equalsIgnoreCase(province)
         || "Tianjin".equalsIgnoreCase(province)
         || "Chongqing".equalsIgnoreCase(province);
   }
}
