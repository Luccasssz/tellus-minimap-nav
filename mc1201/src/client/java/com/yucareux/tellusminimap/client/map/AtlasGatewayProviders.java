package com.yucareux.tellusminimap.client.map;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import java.net.URI;

/** Optional global/regional Atlas endpoints used by geographic knowledge features. */
public final class AtlasGatewayProviders {
   private AtlasGatewayProviders() {}

   public static String knowledgeEndpoint(boolean regionalPreferred) {
      String regional = regionalPreferred
         ? ClientConfig.configuredAtlasRegionalEndpoint()
         : ClientConfig.configuredAtlasGlobalEndpoint();
      if (regional.isBlank() && regionalPreferred) regional = ClientConfig.configuredAtlasGlobalEndpoint();
      if (regional.isBlank()) return "";
      try {
         URI uri = URI.create(regional);
         String scheme = uri.getScheme();
         if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) return "";
      } catch (RuntimeException invalid) {
         return "";
      }
      while (regional.endsWith("/")) regional = regional.substring(0, regional.length() - 1);
      return regional;
   }
}
