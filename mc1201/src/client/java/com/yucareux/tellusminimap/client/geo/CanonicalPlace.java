package com.yucareux.tellusminimap.client.geo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Stable, provider-neutral identity shared by the HUD, map selection, encyclopedia and photo lane.
 *
 * <p>TM52.2 intentionally keeps display text separate from lookup aliases. Only {@link #displayName}
 * is intended for compact UI; aliases are background matching evidence and are never dumped into a
 * player-facing list.</p>
 */
public record CanonicalPlace(
   double latitude,
   double longitude,
   String displayName,
   String localName,
   String englishName,
   List<Alias> aliases,
   String countryCode,
   String country,
   String admin1,
   String admin2,
   String admin3,
   String provider,
   String localeTag,
   double confidence
) {
   public CanonicalPlace {
      displayName = clean(displayName);
      localName = clean(localName);
      englishName = clean(englishName);
      countryCode = clean(countryCode).toLowerCase(Locale.ROOT);
      country = clean(country);
      admin1 = clean(admin1);
      admin2 = clean(admin2);
      admin3 = clean(admin3);
      provider = clean(provider);
      localeTag = normalizeLocale(localeTag);
      confidence = Double.isFinite(confidence) ? Math.max(0.0, Math.min(1.0, confidence)) : 0.0;
      aliases = deduplicate(aliases, displayName, localName, englishName, admin3, admin2, admin1);
      if (displayName.isBlank()) {
         displayName = firstNonBlank(admin3, admin2, admin1, country, localName, englishName);
      }
   }

   public static CanonicalPlace fromAddressLabel(
      double latitude, double longitude, String localeTag, AddressLabel label
   ) {
      AddressLabel safe = label == null ? AddressLabel.empty() : label;
      String display = safe.minimapText();
      List<Alias> aliases = new ArrayList<>();
      add(aliases, display, localeTag, safe.provider());
      add(aliases, safe.display(), localeTag, safe.provider());
      add(aliases, safe.level3(), localeTag, safe.provider());
      add(aliases, safe.level2(), localeTag, safe.provider());
      add(aliases, safe.level1(), localeTag, safe.provider());
      return new CanonicalPlace(
         latitude, longitude, display, display, "", aliases, "", safe.country(), safe.level1(),
         safe.level2(), safe.level3(), safe.provider(), localeTag, safe.hasAddress() ? 0.78 : 0.0
      );
   }

   public CanonicalPlace withAliases(List<Alias> additional) {
      List<Alias> merged = new ArrayList<>(this.aliases);
      if (additional != null) merged.addAll(additional);
      return new CanonicalPlace(
         this.latitude, this.longitude, this.displayName, this.localName, this.englishName, merged,
         this.countryCode, this.country, this.admin1, this.admin2, this.admin3,
         this.provider, this.localeTag, this.confidence
      );
   }

   public CanonicalPlace withStructuredIdentity(
      String countryCode, String country, String admin1, String admin2, String admin3,
      String localName, String englishName, List<Alias> aliases, double confidence
   ) {
      List<Alias> merged = new ArrayList<>(this.aliases);
      if (aliases != null) merged.addAll(aliases);
      return new CanonicalPlace(
         this.latitude, this.longitude, this.displayName,
         firstNonBlank(localName, this.localName), firstNonBlank(englishName, this.englishName), merged,
         firstNonBlank(countryCode, this.countryCode), firstNonBlank(country, this.country),
         firstNonBlank(admin1, this.admin1), firstNonBlank(admin2, this.admin2), firstNonBlank(admin3, this.admin3),
         this.provider, this.localeTag, Math.max(this.confidence, confidence)
      );
   }

   public String identityKey() {
      return normalize(this.countryCode) + "|" + normalize(this.country) + "|" + normalize(this.admin1)
         + "|" + normalize(this.admin2) + "|" + normalize(this.admin3) + "|" + normalize(this.displayName);
   }

   public boolean hasIdentity() { return !this.displayName.isBlank(); }

   public record Alias(String name, String language, String source) {
      public Alias {
         name = clean(name);
         language = normalizeLocale(language);
         source = clean(source);
      }
   }

   private static List<Alias> deduplicate(List<Alias> input, String... implicit) {
      Map<String, Alias> values = new LinkedHashMap<>();
      if (input != null) {
         for (Alias alias : input) {
            if (alias == null || alias.name().isBlank()) continue;
            values.putIfAbsent(normalize(alias.name()), alias);
         }
      }
      if (implicit != null) {
         for (String value : implicit) {
            String clean = clean(value);
            if (!clean.isBlank()) values.putIfAbsent(normalize(clean), new Alias(clean, "", ""));
         }
      }
      return List.copyOf(values.values());
   }

   private static void add(List<Alias> aliases, String value, String language, String source) {
      if (value != null && !value.isBlank()) aliases.add(new Alias(value, language, source));
   }

   private static String normalize(String value) {
      return clean(value).toLowerCase(Locale.ROOT).replaceAll("[\\s/·,，.。()（）\\-—–_]", "");
   }

   private static String normalizeLocale(String value) {
      return clean(value).replace('-', '_').toLowerCase(Locale.ROOT);
   }

   private static String clean(String value) { return Objects.requireNonNullElse(value, "").trim(); }
   private static String firstNonBlank(String... values) {
      if (values != null) for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }
}
