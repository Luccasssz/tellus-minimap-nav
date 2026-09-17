package com.yucareux.tellusminimap.world.data.source;

import java.net.URI;

/** Centralized, operator-replaceable Nominatim endpoint. */
final class NominatimEndpoint {
   private static final String DEFAULT_BASE = "https://nominatim.openstreetmap.org";
   private static final String PROPERTY = "tellusminimap.nominatim.endpoint";

   private NominatimEndpoint() {}

   static URI resolve(String pathAndQuery) {
      String base = System.getProperty(PROPERTY, DEFAULT_BASE).trim();
      if (base.isBlank()) base = DEFAULT_BASE;
      while (base.endsWith("/")) base = base.substring(0, base.length() - 1);

      URI baseUri = URI.create(base);
      String scheme = baseUri.getScheme();
      if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))) {
         throw new IllegalArgumentException(PROPERTY + " must use http or https");
      }
      if (baseUri.getHost() == null || baseUri.getHost().isBlank()) {
         throw new IllegalArgumentException(PROPERTY + " must include a host");
      }
      if (baseUri.getUserInfo() != null || baseUri.getQuery() != null || baseUri.getFragment() != null) {
         throw new IllegalArgumentException(PROPERTY + " must be a base URL without credentials, query, or fragment");
      }
      if (pathAndQuery == null || pathAndQuery.isBlank() || pathAndQuery.charAt(0) != '/') {
         throw new IllegalArgumentException("Nominatim request path must start with '/'");
      }
      return URI.create(base + pathAndQuery);
   }
}
