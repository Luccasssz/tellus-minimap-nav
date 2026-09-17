package com.yucareux.tellusminimap.client.geo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Builds provider-specific query candidates from a {@link CanonicalPlace} without inventing names. */
public final class PlaceAliasResolver {
   private PlaceAliasResolver() {}

   public enum Target { CURRENT_LANGUAGE, WIKIMEDIA, BAIDU, OPEN_MEDIA }

   public static List<String> queries(CanonicalPlace place, Target target, String languageTag) {
      if (place == null || !place.hasIdentity()) return List.of();
      String language = normalizeLocale(languageTag);
      LinkedHashSet<String> out = new LinkedHashSet<>();

      // Current-language labels first for ordinary/global providers.
      addLanguage(out, place, language);
      add(out, place.displayName());
      add(out, place.localName());
      add(out, place.englishName());

      if (target == Target.BAIDU) {
         // Reliable Chinese aliases are useful for foreign places too. No machine translation is
         // performed: every value here must already exist in the structured alias set.
         addLanguage(out, place, "zh_cn");
         addLanguage(out, place, "zh");
         List<String> base = new ArrayList<>(out);
         for (String name : base) {
            addQualified(out, name, place.country());
            addQualified(out, name, place.admin1());
            if (out.size() >= 12) break;
         }
      } else if (target == Target.WIKIMEDIA) {
         addLanguage(out, place, "en");
      }

      // Parent-qualified forms are useful for repeated names such as Cambridge or Springfield.
      List<String> base = new ArrayList<>(out);
      for (String name : base) {
         addQualified(out, name, place.admin1());
         addQualified(out, name, place.country());
         if (out.size() >= 16) break;
      }
      return List.copyOf(out);
   }

   private static void addLanguage(LinkedHashSet<String> out, CanonicalPlace place, String language) {
      String wanted = normalizeLocale(language);
      if (wanted.isBlank()) return;
      String root = wanted.contains("_") ? wanted.substring(0, wanted.indexOf('_')) : wanted;
      for (CanonicalPlace.Alias alias : place.aliases()) {
         String actual = normalizeLocale(alias.language());
         if (actual.equals(wanted) || (!root.isBlank() && actual.equals(root))) add(out, alias.name());
      }
   }

   private static void addQualified(LinkedHashSet<String> out, String name, String parent) {
      String n = clean(name), p = clean(parent);
      if (n.isBlank() || p.isBlank() || normalize(n).equals(normalize(p))) return;
      add(out, containsCjk(n + p) ? n + p : n + ", " + p);
   }

   private static void add(LinkedHashSet<String> out, String value) {
      String safe = clean(value);
      if (!safe.isBlank()) out.add(safe);
   }

   private static boolean containsCjk(String value) {
      for (int i = 0; i < value.length(); i++) {
         char c = value.charAt(i);
         if ((c >= '\u3400' && c <= '\u9fff') || (c >= '\uf900' && c <= '\ufaff')) return true;
      }
      return false;
   }

   private static String normalize(String value) {
      return clean(value).toLowerCase(Locale.ROOT).replaceAll("[\\s/·,，.。()（）\\-—–_]", "");
   }
   private static String normalizeLocale(String value) { return clean(value).replace('-', '_').toLowerCase(Locale.ROOT); }
   private static String clean(String value) { return value == null ? "" : value.trim(); }
}
