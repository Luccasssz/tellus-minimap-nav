package com.yucareux.tellusminimap.client.atlas;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Conservative title aliases for geographic encyclopedia lookups.
 *
 * <p>Reverse geocoders outside mainland China often return Traditional-Chinese place names while
 * Baidu Baike commonly exposes the same lemma in Simplified Chinese.  The mod must not treat those
 * spelling variants as different administrative entities.  This helper intentionally folds only a
 * bounded set of common geographic characters; it is not a general-purpose Chinese converter.</p>
 */
final class GeoTitleAliases {
   private GeoTitleAliases() {}

   static List<String> lookupVariants(String value) {
      String original = clean(value);
      if (original.isBlank()) return List.of();
      LinkedHashSet<String> variants = new LinkedHashSet<>();
      variants.add(original);
      String folded = foldDisplay(original);
      if (!folded.isBlank()) variants.add(folded);
      String traditional = traditionalDisplay(original);
      if (!traditional.isBlank()) variants.add(traditional);
      return List.copyOf(variants);
   }

   static boolean equivalent(String left, String right) {
      String a = compact(left), b = compact(right);
      return !a.isBlank() && a.equals(b);
   }

   /**
    * Geographic title compatibility used after an exact-title redirect or a search fallback.
    *
    * <p>Besides CJK parent-prefix forms such as “北京市朝阳区” -> “朝阳区”, Wikipedia commonly
    * canonicalizes western place names as “Mountain View, California” while reverse geocoders
    * naturally produce “California, Santa Clara County, Mountain View”.  Accept those only when
    * the two titles share at least two explicit comma/slash components, or when a one-component
    * leaf is the leading component of the canonical article title.  Administrative parent and
    * coordinate validation is still performed by GeoKnowledgeService before a scoped article is
    * accepted, so this helper deliberately does not try to prove geographic identity by itself.
    */
   static boolean requestedCanResolveTo(String requested, String actual) {
      String a = compact(requested), b = compact(actual);
      if (a.isBlank() || b.isBlank()) return false;
      if (a.equals(b) || a.endsWith(b)) return true;

      List<String> requestParts = titleParts(requested);
      List<String> actualParts = titleParts(actual);
      if (requestParts.isEmpty() || actualParts.isEmpty()) return false;

      int shared = 0;
      for (String requestPart : requestParts) {
         for (String actualPart : actualParts) {
            if (requestPart.equals(actualPart)) { shared++; break; }
         }
      }
      if (shared >= 2) return true;

      // A plain leaf request may legitimately resolve to the usual "Leaf, Parent" article form.
      return requestParts.size() == 1 && actualParts.size() > 1
         && requestParts.get(0).equals(actualParts.get(0));
   }

   private static List<String> titleParts(String value) {
      String input = clean(value);
      if (input.isBlank()) return List.of();
      LinkedHashSet<String> parts = new LinkedHashSet<>();
      for (String raw : input.split("[,，/·]+")) {
         String token = compact(raw);
         if (!token.isBlank()) parts.add(token);
      }
      return List.copyOf(parts);
   }

   static String compact(String value) {
      return foldDisplay(clean(value)).toLowerCase(Locale.ROOT)
         .replaceAll("[\\s/·,，.。()（）\\-—–_]", "");
   }

   static String foldDisplay(String value) {
      String input = clean(value);
      if (input.isBlank()) return input;
      StringBuilder out = new StringBuilder(input.length());
      for (int i = 0; i < input.length(); i++) out.append(fold(input.charAt(i)));
      return out.toString();
   }

   private static char fold(char value) {
      return switch (value) {
         case '臺' -> '台';
         case '灣' -> '湾';
         case '區' -> '区';
         case '縣' -> '县';
         case '鄉' -> '乡';
         case '鎮' -> '镇';
         case '門' -> '门';
         case '東' -> '东';
         case '龍' -> '龙';
         case '鳳' -> '凤';
         case '義' -> '义';
         case '興' -> '兴';
         case '樂' -> '乐';
         case '豐' -> '丰';
         case '萬' -> '万';
         case '華' -> '华';
         case '國' -> '国';
         case '寧' -> '宁';
         case '陽' -> '阳';
         case '陰' -> '阴';
         case '橋' -> '桥';
         case '頭' -> '头';
         case '營' -> '营';
         case '羅' -> '罗';
         case '馬' -> '马';
         case '關' -> '关';
         case '雲' -> '云';
         case '蘭' -> '兰';
         case '後' -> '后';
         case '內' -> '内';
         case '學' -> '学';
         case '將' -> '将';
         case '歸' -> '归';
         case '樹' -> '树';
         case '壢' -> '坜';
         case '龜' -> '龟';
         case '壽' -> '寿';
         case '岡' -> '冈';
         case '鹽' -> '盐';
         case '嶼' -> '屿';
         case '島' -> '岛';
         case '澤' -> '泽';
         case '濱' -> '滨';
         case '濟' -> '济';
         case '慶' -> '庆';
         case '劃' -> '划';
         case '廣' -> '广';
         case '開' -> '开';
         case '發' -> '发';
         default -> value;
      };
   }

   /** Reverse lookup-only variants for common administrative names (for example 六甲区 -> 六甲區). */
   static String traditionalDisplay(String value) {
      String input = clean(value);
      if (input.isBlank()) return input;
      StringBuilder out = new StringBuilder(input.length());
      for (int i = 0; i < input.length(); i++) out.append(traditional(input.charAt(i)));
      return out.toString();
   }

   private static char traditional(char value) {
      return switch (value) {
         case '台' -> '臺';
         case '湾' -> '灣';
         case '区' -> '區';
         case '县' -> '縣';
         case '乡' -> '鄉';
         case '镇' -> '鎮';
         case '门' -> '門';
         case '东' -> '東';
         case '龙' -> '龍';
         case '凤' -> '鳳';
         case '义' -> '義';
         case '兴' -> '興';
         case '乐' -> '樂';
         case '丰' -> '豐';
         case '万' -> '萬';
         case '华' -> '華';
         case '国' -> '國';
         case '宁' -> '寧';
         case '阳' -> '陽';
         case '阴' -> '陰';
         case '桥' -> '橋';
         case '头' -> '頭';
         case '营' -> '營';
         case '罗' -> '羅';
         case '马' -> '馬';
         case '关' -> '關';
         case '云' -> '雲';
         case '兰' -> '蘭';
         case '后' -> '後';
         case '内' -> '內';
         case '学' -> '學';
         case '将' -> '將';
         case '归' -> '歸';
         case '树' -> '樹';
         case '坜' -> '壢';
         case '龟' -> '龜';
         case '寿' -> '壽';
         case '冈' -> '岡';
         case '盐' -> '鹽';
         case '屿' -> '嶼';
         case '岛' -> '島';
         case '泽' -> '澤';
         case '滨' -> '濱';
         case '济' -> '濟';
         case '庆' -> '慶';
         case '划' -> '劃';
         case '广' -> '廣';
         case '开' -> '開';
         case '发' -> '發';
         default -> value;
      };
   }

   private static String clean(String value) { return value == null ? "" : value.trim(); }
}
