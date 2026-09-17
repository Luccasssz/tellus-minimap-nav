package com.yucareux.tellusminimap.client.config;

/** User-visible place-name routing strategy. */
public enum GeocodingMode {
   /** Use configured regional/global accelerators first, then the zero-key public repair chain. */
   AUTO_FAST,
   /** Compatibility mode: use the original Photon -> delayed Nominatim public chain only. */
   LEGACY_PUBLIC;

   public GeocodingMode next() {
      GeocodingMode[] values = values();
      return values[(this.ordinal() + 1) % values.length];
   }
}
