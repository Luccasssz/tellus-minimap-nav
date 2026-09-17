package com.yucareux.tellusminimap.client.atlas;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import com.yucareux.tellusminimap.client.geo.AddressLabel;

/** Precise full-encyclopedia geographic context. HUD code deliberately does not use this level. */
public record GeoContext(
   boolean water,
   String continent,
   String country,
   String admin1,
   String admin2,
   String admin3,
   String town,
   String village,
   String neighbourhood,
   String ocean,
   String sea,
   String countryCode,
   String provider
) {
   public static final GeoContext EMPTY = new GeoContext(false, "", "", "", "", "", "", "", "", "", "", "", "");

   public GeoContext {
      continent = display(continent); country = display(country); admin1 = display(admin1); admin2 = display(admin2); admin3 = display(admin3);
      town = display(town); village = display(village); neighbourhood = display(neighbourhood); ocean = display(ocean); sea = display(sea);
      countryCode = clean(countryCode).toLowerCase(Locale.ROOT); provider = clean(provider);
      // Some third-party geocoders label Taiwan/Hong Kong/Macau with a generic CN country code.
      // Explicit regional names are stronger evidence for display identity than that coarse code,
      // so normalize them before applying the top-level naming contract.
      String specialCode = inferredSpecialCode(country, admin1);
      if (!specialCode.isBlank()) countryCode = specialCode;

      // The encyclopedia and minimap share the same top-level naming contract, regardless of
      // whether context came from Photon, Atlas, or another configured provider. ISO code wins;
      // obvious textual aliases are only used when a provider omitted the code entirely.
      if ("tw".equals(countryCode)) {
         country = "台湾";
         if (isTaiwanOrChinaTop(admin1)) admin1 = "";
      } else if ("hk".equals(countryCode)) {
         country = "香港";
         if (isHongKongOrChinaTop(admin1)) admin1 = "";
      } else if ("mo".equals(countryCode) || "mac".equals(countryCode)) {
         country = "澳门";
         if (isMacauOrChinaTop(admin1)) admin1 = "";
      }
   }

   public String breadcrumb() {
      LinkedHashSet<String> values = new LinkedHashSet<>();
      if (this.water) {
         add(values, this.ocean); add(values, this.sea);
      } else {
         add(values, this.continent); add(values, this.country); add(values, this.admin1); add(values, this.admin2); add(values, this.admin3);
         add(values, this.town); add(values, this.village); add(values, this.neighbourhood);
      }
      return String.join(" / ", values);
   }


   /** Most-specific locality first, followed by parent administrative areas for legacy fallback. */
   public List<String> encyclopediaTitles() {
      LinkedHashSet<String> values = new LinkedHashSet<>();
      if (this.water) { add(values, this.sea); add(values, this.ocean); }
      else {
         add(values, this.village); add(values, this.town); add(values, this.admin3);
         add(values, this.admin2); add(values, this.admin1);
      }
      return List.copyOf(values);
   }

   /** Title candidates for an explicitly selected administrative scope. */
   public List<String> encyclopediaTitles(GeoAdminLevel level) {
      if (this.water) return encyclopediaTitles();
      GeoAdminLevel effective = level == null ? GeoAdminLevel.ADMIN3 : level;
      String leaf = titleFor(effective);
      if (leaf.isBlank()) return List.of();
      LinkedHashSet<String> values = new LinkedHashSet<>();
      // Reverse geocoders naturally produce parent-first hierarchies, while Wikipedia often names
      // western administrative articles as "Leaf, Parent".  Offer both forms before the plain leaf.
      String qualified = qualifiedTitle(effective);
      add(values, qualified);
      if (!containsCjk(leaf)) {
         String immediateParent = immediateParentFor(effective);
         if (!immediateParent.isBlank()) add(values, leaf + ", " + immediateParent);
         if (!this.admin1.isBlank() && !this.admin1.equalsIgnoreCase(immediateParent)
            && !this.admin1.equalsIgnoreCase(leaf)) {
            add(values, leaf + ", " + this.admin1);
         }
      }
      add(values, leaf);
      return List.copyOf(values);
   }

   private String immediateParentFor(GeoAdminLevel level) {
      if (level == null || level == GeoAdminLevel.COUNTRY) return "";
      for (int i = level.ordinal() - 1; i >= 0; i--) {
         String value = titleFor(GeoAdminLevel.values()[i]);
         if (!value.isBlank()) return value;
      }
      return "";
   }

   public GeoAdminLevel nearestAvailable(GeoAdminLevel requested) {
      if (this.water) return GeoAdminLevel.COUNTRY;
      GeoAdminLevel start = requested == null ? GeoAdminLevel.ADMIN3 : requested;
      if (!titleFor(start).isBlank()) return start;
      // A scope selector must fall back to a broader administrative unit before it ever jumps to
      // a finer locality. ADMIN3 without a county/district should therefore show ADMIN2, not a town.
      for (int i = start.ordinal() - 1; i >= 0; i--) {
         GeoAdminLevel candidate = GeoAdminLevel.values()[i];
         if (!titleFor(candidate).isBlank()) return candidate;
      }
      for (int i = start.ordinal() + 1; i < GeoAdminLevel.values().length; i++) {
         GeoAdminLevel candidate = GeoAdminLevel.values()[i];
         if (!titleFor(candidate).isBlank()) return candidate;
      }
      return GeoAdminLevel.COUNTRY;
   }

   public String titleFor(GeoAdminLevel level) {
      GeoAdminLevel effective = level == null ? GeoAdminLevel.ADMIN3 : level;
      return switch (effective) {
         case COUNTRY -> this.country;
         case ADMIN1 -> this.admin1;
         case ADMIN2 -> this.admin2;
         case ADMIN3 -> this.admin3;
         case TOWN -> this.town;
         case VILLAGE -> this.village;
      };
   }

   public List<String> parentTitlesFor(GeoAdminLevel level) {
      if (this.water) return List.of();
      LinkedHashSet<String> values = new LinkedHashSet<>();
      int stop = (level == null ? GeoAdminLevel.ADMIN3 : level).ordinal();
      for (int i = 0; i < stop; i++) add(values, titleFor(GeoAdminLevel.values()[i]));
      return List.copyOf(values);
   }

   private String qualifiedTitle(GeoAdminLevel level) {
      if (level == GeoAdminLevel.COUNTRY) return this.country;
      List<String> values = new ArrayList<>();
      for (int i = 1; i <= level.ordinal(); i++) {
         String value = titleFor(GeoAdminLevel.values()[i]);
         if (!value.isBlank() && !values.contains(value)) values.add(value);
      }
      if (values.isEmpty()) return "";
      boolean cjk = values.stream().anyMatch(GeoContext::containsCjk);
      return String.join(cjk ? "" : ", ", values);
   }

   private static boolean containsCjk(String value) {
      if (value == null) return false;
      for (int i = 0; i < value.length(); i++) {
         char c = value.charAt(i);
         if ((c >= '\u3400' && c <= '\u9fff') || (c >= '\uf900' && c <= '\ufaff')) return true;
      }
      return false;
   }

   private static String inferredSpecialCode(String country, String admin1) {
      String c = clean(country);
      String a1 = clean(admin1);
      if (isTaiwanOrChinaTop(c) && !isChinaTop(c) || isTaiwanOrChinaTop(a1) && !isChinaTop(a1)) return "tw";
      if (isHongKongOrChinaTop(c) && !isChinaTop(c) || isHongKongOrChinaTop(a1) && !isChinaTop(a1)) return "hk";
      if (isMacauOrChinaTop(c) && !isChinaTop(c) || isMacauOrChinaTop(a1) && !isChinaTop(a1)) return "mo";
      return "";
   }

   private static boolean isChinaTop(String value) {
      String text = clean(value).toLowerCase(Locale.ROOT);
      return text.equals("中国") || text.equals("中國") || text.equals("中华人民共和国") || text.equals("中華人民共和國")
         || text.equals("china") || text.equals("people's republic of china") || text.equals("peoples republic of china") || text.equals("prc");
   }

   private static boolean isTaiwanOrChinaTop(String value) {
      String text = AddressLabel.normalizePoliticalDisplayText(clean(value));
      String folded = text.toLowerCase(Locale.ROOT);
      return isChinaTop(text) || text.contains("台湾") || text.contains("臺灣")
         || folded.equals("taiwan") || folded.equals("roc") || folded.contains("republic of china")
         || folded.contains("taiwan, province of china") || folded.equals("china, taiwan")
         || folded.equals("taiwan, china") || folded.equals("taiwan (china)") || folded.equals("taiwan province");
   }

   private static boolean isHongKongOrChinaTop(String value) {
      String text = clean(value);
      String folded = text.toLowerCase(Locale.ROOT);
      return isChinaTop(text) || text.contains("香港") || folded.equals("hong kong") || folded.contains("hong kong sar")
         || folded.equals("hong kong, china") || folded.equals("hong kong (china)");
   }

   private static boolean isMacauOrChinaTop(String value) {
      String text = clean(value);
      String folded = text.toLowerCase(Locale.ROOT);
      return isChinaTop(text) || text.contains("澳门") || text.contains("澳門") || folded.equals("macao") || folded.equals("macau")
         || folded.contains("macao sar") || folded.contains("macau sar") || folded.equals("macao, china")
         || folded.equals("macau, china") || folded.equals("macao (china)") || folded.equals("macau (china)");
   }

   /** Country titles are a separate fallback tier so they never hide a useful nearby local article. */
   public List<String> countryTitles() {
      if (this.water) return List.of();
      LinkedHashSet<String> values = new LinkedHashSet<>();
      add(values, this.country);
      add(values, englishCountryName(this.countryCode));
      return List.copyOf(values);
   }

   public String preciseLocality() {
      if (this.water) return !this.sea.isBlank() ? this.sea : this.ocean;
      if (!this.neighbourhood.isBlank()) return this.neighbourhood;
      if (!this.village.isBlank()) return this.village;
      if (!this.town.isBlank()) return this.town;
      if (!this.admin3.isBlank()) return this.admin3;
      if (!this.admin2.isBlank()) return this.admin2;
      return this.admin1;
   }

   private static void add(LinkedHashSet<String> values, String value) { if (value != null && !value.isBlank()) values.add(value); }

   private static String englishCountryName(String countryCode) {
      String code = clean(countryCode).toUpperCase(Locale.ROOT);
      if (!code.matches("[A-Z]{2}")) return "";
      try {
         return new Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH);
      } catch (RuntimeException ignored) {
         return "";
      }
   }

   private static String clean(String value) { return Objects.requireNonNullElse(value, "").trim(); }
   private static String display(String value) { return AddressLabel.normalizePoliticalDisplayText(clean(value)); }
}
