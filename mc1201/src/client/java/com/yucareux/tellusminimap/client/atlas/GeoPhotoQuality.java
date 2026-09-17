package com.yucareux.tellusminimap.client.atlas;

import java.util.Locale;
import java.util.Set;

/** Shared conservative filtering for encyclopedia lead images and discovered photographs. */
final class GeoPhotoQuality {
   private static final Set<String> REJECT = Set.of(
      "map", "locator", "location map", "administrative map", "boundary map", "flag", "coat of arms",
      "emblem", "logo", "seal", "diagram", "chart", "graph", "infographic", "screenshot", "scan",
      "signature", "icon", "symbol", "portrait", "selfie", "地图", "地圖", "区划图", "區劃圖", "行政区划",
      "行政區劃", "定位图", "定位圖", "旗帜", "旗幟", "徽章", "徽标", "徽標", "标志", "標誌",
      "示意图", "示意圖", "统计图", "統計圖", "截图", "截圖", "肖像", "自拍"
   );

   private GeoPhotoQuality() {}

   static boolean rejectText(String text) {
      String value = text == null ? "" : text.toLowerCase(Locale.ROOT);
      for (String word : REJECT) if (value.contains(word)) return true;
      return false;
   }

   static boolean usableLead(GeoArticle article) {
      if (article == null || !article.hasImage()) return false;
      String description = article.title() + " " + article.imageCaption();
      return !rejectText(description);
   }

   static boolean usable(GeoPhoto photo) {
      return photo != null && photo.available() && !rejectText(photo.caption());
   }
}
