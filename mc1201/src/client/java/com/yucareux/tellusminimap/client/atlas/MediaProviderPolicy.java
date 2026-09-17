package com.yucareux.tellusminimap.client.atlas;

import java.util.ArrayList;
import java.util.List;

/** Pure fallback-tier planning for Atlas media; provider execution remains in GeoMediaService. */
final class MediaProviderPolicy {
   enum Provider {
      REGIONAL_GATEWAY,
      GLOBAL_GATEWAY,
      WIKIMEDIA,
      AMAP,
      BAIDU_MAPS,
      OPENVERSE
   }

   record LookupPlan(
      boolean regionalGateway,
      boolean globalGateway,
      List<Provider> reusableSequential,
      List<Provider> localParallel,
      List<Provider> broadSequential
   ) {}

   record VideoPlan(boolean regionalGateway, List<Provider> secondarySequential) {}

   private MediaProviderPolicy() {}

   static LookupPlan lookup(
      boolean mainlandChina,
      String regionalEndpoint,
      String globalEndpoint,
      boolean hasAMapKey,
      boolean hasBaiduMapKey,
      boolean directWikimediaEnabled,
      boolean openverseEnabled
   ) {
      List<Provider> reusable = directWikimediaEnabled ? List.of(Provider.WIKIMEDIA) : List.of();
      List<Provider> local = new ArrayList<>(2);
      if (mainlandChina && hasAMapKey) local.add(Provider.AMAP);
      if (mainlandChina && hasBaiduMapKey) local.add(Provider.BAIDU_MAPS);
      List<Provider> broad = openverseEnabled ? List.of(Provider.OPENVERSE) : List.of();
      boolean regional = present(regionalEndpoint);
      boolean global = present(globalEndpoint) && !sameEndpoint(globalEndpoint, regionalEndpoint);
      return new LookupPlan(regional, global, reusable, List.copyOf(local), broad);
   }

   static VideoPlan videos(String regionalEndpoint, String globalEndpoint, boolean directWikimediaEnabled) {
      List<Provider> secondary = new ArrayList<>(2);
      if (present(globalEndpoint) && !sameEndpoint(globalEndpoint, regionalEndpoint)) secondary.add(Provider.GLOBAL_GATEWAY);
      if (directWikimediaEnabled) secondary.add(Provider.WIKIMEDIA);
      return new VideoPlan(present(regionalEndpoint), List.copyOf(secondary));
   }

   static boolean mediaSatisfied(GeoMediaSet set, boolean includeVideo) {
      if (set == null) return false;
      int enoughPhotos = includeVideo ? 3 : 2;
      return set.photos().size() >= enoughPhotos && (!includeVideo || !set.videos().isEmpty());
   }

   private static boolean present(String endpoint) {
      return endpoint != null && !endpoint.isBlank();
   }

   static boolean sameEndpoint(String a, String b) {
      if (!present(a) || !present(b)) return false;
      return stripTrailingSlash(a).equalsIgnoreCase(stripTrailingSlash(b));
   }

   private static String stripTrailingSlash(String value) {
      int end = value.length();
      while (end > 0 && value.charAt(end - 1) == '/') end--;
      return value.substring(0, end);
   }
}
