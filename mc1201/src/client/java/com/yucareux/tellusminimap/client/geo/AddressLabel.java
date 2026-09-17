package com.yucareux.tellusminimap.client.geo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public record AddressLabel(String country, String level1, String level2, String level3, String display, String provider, boolean coordinateFallback) {
   public AddressLabel {
      country = normalizePoliticalDisplayText(clean(country));
      level1 = normalizePoliticalDisplayText(clean(level1));
      level2 = normalizePoliticalDisplayText(clean(level2));
      level3 = normalizePoliticalDisplayText(clean(level3));
      display = normalizePoliticalDisplayText(clean(display));
      provider = clean(provider);
      if (display.isBlank()) {
         display = join(country, level1, level2, level3);
      }
   }

   public static AddressLabel empty() {
      return new AddressLabel("", "", "", "", "", "", true);
   }


   public boolean hasAddress() {
      return !this.coordinateFallback && !this.display.isBlank();
   }

   /**
    * Compact label used by the minimap. It intentionally stops at a stable county/district-like
    * level instead of displaying a long country/province/city chain.
    */
   public String lowestStableLevel() {
      if (!this.level3.isBlank()) {
         return this.level3;
      }

      if (!this.level2.isBlank()) {
         return this.level2;
      }

      if (!this.level1.isBlank()) {
         return this.level1;
      }

      if (!this.country.isBlank()) {
         return this.country;
      }

      return this.display;
   }

   public String minimapText() {
      String compact = this.lowestStableLevel();
      return compact.isBlank() ? "" : compact;
   }

   /** Backward-compatible compact text. New large-map code should use {@link #breadcrumb()}. */
   public String hudText() {
      return this.minimapText();
   }

   /** Full de-duplicated administrative hierarchy for the large map and encyclopedia cards. */
   public String breadcrumb() {
      String hierarchy = join(this.country, this.level1, this.level2, this.level3);
      if (!hierarchy.isBlank()) return hierarchy;
      return this.display.isBlank() ? "" : this.display;
   }

   public static String formatCoordinates(double latitude, double longitude, int availableWidth) {
      int precision = availableWidth < 105 ? 3 : availableWidth < 165 ? 4 : 5;
      return String.format(Locale.ROOT, "%." + precision + "f, %." + precision + "f", latitude, longitude);
   }

   private static String clean(String text) {
      if (text == null || text.isBlank()) return "";
      // Reverse-geocoder text is remote/untrusted UI content. Keep labels one-line and neutral:
      // provider newlines/control characters must not break the compact card, and Minecraft legacy
      // formatting codes must never be able to recolor or obfuscate a place name.
      String value = text.replaceAll("(?i)§[0-9A-FK-ORX]", "")
         .replaceAll("[\\p{Cc}\\p{Cf}&&[^\\t\\n\\r]]", " ")
         .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
         .replaceAll("\\s+", " ").trim();
      return value;
   }

   public static String normalizePoliticalDisplayText(String text) {
      String value = clean(text);
      if (value.isBlank()) return "";
      String taiwan = "台湾";
      String legacySimplified = "\u4e2d\u534e\u6c11\u56fd";
      String legacyTraditional = "\u4e2d\u83ef\u6c11\u570b";
      String legacyEnglish = "Republic" + " of China";
      value = value.replace(legacySimplified, taiwan).replace(legacyTraditional, taiwan);
      value = Pattern.compile(Pattern.quote(legacyEnglish), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
         .matcher(value).replaceAll(taiwan);
      return value;
   }

   private static String join(String... parts) {
      List<String> filtered = new ArrayList<>(parts.length);
      for (String part : parts) {
         String clean = normalizePoliticalDisplayText(clean(part));
         if (!clean.isBlank() && !filtered.contains(clean)) {
            filtered.add(clean);
         }
      }

      return String.join(" / ", filtered);
   }
}
