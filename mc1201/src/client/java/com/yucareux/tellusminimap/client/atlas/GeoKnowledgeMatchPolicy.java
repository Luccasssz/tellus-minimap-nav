package com.yucareux.tellusminimap.client.atlas;

/** Context-sensitive radius for accepting coordinate-nearby encyclopedia entities. */
public final class GeoKnowledgeMatchPolicy {
   private GeoKnowledgeMatchPolicy() {}

   public static double nearbyRadiusMeters(GeoContext context) {
      if (context == null) return 3500.0;
      if (context.water()) {
         if (!context.ocean().isBlank()) return 18000.0;
         if (!context.sea().isBlank()) return 12000.0;
         return 10000.0;
      }
      if (!context.neighbourhood().isBlank()) return 1200.0;
      if (!context.village().isBlank()) return 2500.0;
      if (!context.town().isBlank()) return 4500.0;
      if (!context.admin3().isBlank()) return 7000.0;
      if (!context.admin2().isBlank()) return 10000.0;
      if (!context.admin1().isBlank()) return 12000.0;
      return 3500.0;
   }
}
