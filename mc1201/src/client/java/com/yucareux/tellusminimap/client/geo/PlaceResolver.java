package com.yucareux.tellusminimap.client.geo;

import java.util.List;

/**
 * TM52.2 boundary that prevents raw reverse-provider strings from being consumed independently by
 * each feature. The initial resolver is deliberately conservative: it preserves the already-tested
 * {@link AddressLabel} display contract and promotes it into a shared {@link CanonicalPlace}.
 */
public final class PlaceResolver {
   private PlaceResolver() {}

   public static CanonicalPlace resolve(double latitude, double longitude, String localeTag, AddressLabel label) {
      return CanonicalPlace.fromAddressLabel(latitude, longitude, localeTag, label);
   }

   public static CanonicalPlace enrich(
      CanonicalPlace base,
      String countryCode,
      String country,
      String admin1,
      String admin2,
      String admin3,
      String localName,
      String englishName,
      List<CanonicalPlace.Alias> aliases,
      double confidence
   ) {
      if (base == null) return null;
      return base.withStructuredIdentity(countryCode, country, admin1, admin2, admin3, localName, englishName, aliases, confidence);
   }
}
