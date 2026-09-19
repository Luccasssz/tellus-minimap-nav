package com.yucareux.tellusminimap.client.geo;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Small session store that lets the minimap, selected-place panel and encyclopedia share the same
 * resolved administrative identity instead of running visually independent provider races.
 *
 * <p>This is intentionally not a gazetteer. Entries only come from successful online reverse
 * geocoding in the current client session and are bounded in memory.</p>
 */
public final class PlaceIdentityStore {
   private static final PlaceIdentityStore INSTANCE = new PlaceIdentityStore();
   private static final int MAX_ENTRIES = 192;
   private static final long MAX_AGE_NANOS = 10L * 60L * 1_000_000_000L;
   private static final double SAME_QUERY_EPSILON_DEGREES = 0.000001;
   private static final double EARTH_RADIUS_METERS = 6_371_008.8;

   private final Map<Key, Entry> entries = new LinkedHashMap<>(48, 0.75F, true) {
      @Override protected boolean removeEldestEntry(Map.Entry<Key, PlaceIdentityStore.Entry> eldest) {
         return size() > MAX_ENTRIES;
      }
   };

   public static PlaceIdentityStore get() { return INSTANCE; }
   private PlaceIdentityStore() {}

   public synchronized void put(double latitude, double longitude, String localeTag, AddressLabel label) {
      if (label == null || !label.hasAddress() || !Double.isFinite(latitude) || !Double.isFinite(longitude)) return;
      this.put(PlaceResolver.resolve(latitude, longitude, localeTag, label), label);
   }

   public synchronized void put(CanonicalPlace place) {
      if (place == null || !place.hasIdentity()) return;
      AddressLabel label = new AddressLabel(
         place.country(), place.admin1(), place.admin2(), place.admin3(), place.displayName(), place.provider(), false
      );
      this.put(place, label);
   }

   private void put(CanonicalPlace place, AddressLabel label) {
      if (place == null || label == null || !label.hasAddress()) return;
      if (!Double.isFinite(place.latitude()) || !Double.isFinite(place.longitude())) return;
      String locale = normalizeLocale(place.localeTag());
      this.entries.put(key(place.latitude(), place.longitude(), locale),
         new Entry(place.latitude(), place.longitude(), locale, label, place, System.nanoTime()));
   }

   public synchronized Match nearest(double latitude, double longitude, String localeTag, double maxDistanceMeters) {
      if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) return null;
      String locale = normalizeLocale(localeTag);
      long now = System.nanoTime();
      this.entries.entrySet().removeIf(entry -> now - entry.getValue().resolvedAtNanos() > MAX_AGE_NANOS);
      Entry best = null;
      double bestDistance = Math.max(1.0, maxDistanceMeters);
      for (Entry entry : this.entries.values()) {
         if (!entry.localeTag().equals(locale) || entry.label() == null || !entry.label().hasAddress()) continue;
         // A resolved identity belongs to one reverse-geocoding query. Distance-only reuse lets a
         // nearby village/county silently take ownership of a newly selected point.
         if (Math.abs(latitude - entry.latitude()) > SAME_QUERY_EPSILON_DEGREES
            || Math.abs(longitude - entry.longitude()) > SAME_QUERY_EPSILON_DEGREES) continue;
         double distance = distanceMeters(latitude, longitude, entry.latitude(), entry.longitude());
         if (distance <= bestDistance) {
            best = entry;
            bestDistance = distance;
         }
      }
      return best == null ? null : new Match(
         best.latitude(), best.longitude(), best.label(), best.canonical(), bestDistance, best.resolvedAtNanos()
      );
   }

   public synchronized CanonicalMatch canonicalNearest(double latitude, double longitude, String localeTag, double maxDistanceMeters) {
      Match match = this.nearest(latitude, longitude, localeTag, maxDistanceMeters);
      return match == null || match.canonical() == null ? null
         : new CanonicalMatch(match.canonical(), match.distanceMeters(), match.resolvedAtNanos());
   }

   public synchronized void clear() { this.entries.clear(); }

   private static Key key(double latitude, double longitude, String locale) {
      return new Key(Double.doubleToLongBits(latitude), Double.doubleToLongBits(longitude), locale);
   }

   private static String normalizeLocale(String value) {
      return value == null ? "" : value.trim().replace('-', '_').toLowerCase(Locale.ROOT);
   }

   private static double distanceMeters(double latA, double lonA, double latB, double lonB) {
      double aLat = Math.toRadians(latA), bLat = Math.toRadians(latB);
      double dLat = Math.toRadians(latB - latA), dLon = Math.toRadians(lonB - lonA);
      double sinLat = Math.sin(dLat / 2.0), sinLon = Math.sin(dLon / 2.0);
      double h = sinLat * sinLat + Math.cos(aLat) * Math.cos(bLat) * sinLon * sinLon;
      return 2.0 * EARTH_RADIUS_METERS * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0.0, 1.0 - h)));
   }

   private record Entry(
      double latitude, double longitude, String localeTag, AddressLabel label, CanonicalPlace canonical, long resolvedAtNanos
   ) {}
   private record Key(long latitudeBits, long longitudeBits, String localeTag) {}
   public record Match(
      double latitude, double longitude, AddressLabel label, CanonicalPlace canonical, double distanceMeters, long resolvedAtNanos
   ) {}
   public record CanonicalMatch(CanonicalPlace place, double distanceMeters, long resolvedAtNanos) {}
}
