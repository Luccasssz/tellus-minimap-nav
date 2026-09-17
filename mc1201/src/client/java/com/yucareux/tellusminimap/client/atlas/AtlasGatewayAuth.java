package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Adds the optional Atlas bearer credential only to explicitly configured Atlas origins. */
public final class AtlasGatewayAuth {
   private AtlasGatewayAuth() {}

   public static Map<String, String> headers(URI uri, Map<String, String> base) {
      LinkedHashMap<String, String> headers = new LinkedHashMap<>();
      if (base != null) headers.putAll(base);
      String token = ClientConfig.configuredAtlasGatewayToken();
      if (!token.isBlank() && isConfiguredAtlasOrigin(uri)) headers.put("Authorization", "Bearer " + token);
      return Map.copyOf(headers);
   }

   public static boolean isConfiguredAtlasOrigin(URI uri) {
      if (uri == null || uri.getHost() == null) return false;
      return sameOrigin(uri, ClientConfig.configuredAtlasRegionalEndpoint())
         || sameOrigin(uri, ClientConfig.configuredAtlasGlobalEndpoint())
         || sameOrigin(uri, ClientConfig.configuredTranslationGatewayEndpoint());
   }

   private static boolean sameOrigin(URI request, String configured) {
      if (configured == null || configured.isBlank()) return false;
      try {
         URI endpoint = URI.create(configured.trim());
         if (endpoint.getHost() == null) return false;
         return normalized(request.getScheme()).equals(normalized(endpoint.getScheme()))
            && normalized(request.getHost()).equals(normalized(endpoint.getHost()))
            && effectivePort(request) == effectivePort(endpoint);
      } catch (RuntimeException ignored) { return false; }
   }

   private static String normalized(String value) { return value == null ? "" : value.toLowerCase(Locale.ROOT); }
   private static int effectivePort(URI uri) {
      if (uri.getPort() >= 0) return uri.getPort();
      return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
   }
}
