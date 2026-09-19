package com.yucareux.tellusminimap.client.screen;

import java.net.URI;
import java.util.Map;
import net.minecraft.util.Util;

/** Hard-coded official destinations used by setup screens. Network responses never control these links. */
public final class OfficialLinks {
   public static final String BIG_DATA_CLOUD = "https://www.bigdatacloud.com/account";
   public static final String GEOAPIFY = "https://myprojects.geoapify.com/";
   public static final String AMAP = "https://console.amap.com/dev/key/app";
   public static final String BAIDU = "https://console.bce.baidu.com/ai-engine/old/#/ai/knowledge";
   public static final String YOUTUBE = "https://console.cloud.google.com/apis/library/youtube.googleapis.com";

   private static final Map<String, String> ALLOWED = Map.of(
      "bigdatacloud", BIG_DATA_CLOUD,
      "geoapify", GEOAPIFY,
      "amap", AMAP,
      "baidu", BAIDU,
      "youtube", YOUTUBE
   );

   private OfficialLinks() {}

   public static boolean open(String id) {
      String url = ALLOWED.get(id == null ? "" : id.toLowerCase(java.util.Locale.ROOT));
      if (url == null) return false;
      try {
         URI uri = URI.create(url);
         if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
         Util.getPlatform().openUri(uri);
         return true;
      } catch (RuntimeException error) {
         return false;
      }
   }
}
