package com.yucareux.tellusminimap.client.geo;

import com.yucareux.tellusminimap.client.minimap.ClientMinimapState;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapSettings;
import com.yucareux.tellusminimap.world.data.source.ReverseGeocoder;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;

/**
 * Stable HUD location resolver.
 *
 * <p>Movement never cancels an already-issued reverse-geocoding request. While one lookup is in
 * flight we coalesce all movement into one newest pending coordinate; a completed stale result is
 * cached but is only promoted to the HUD when it is still near the newest position. The previous
 * valid place name remains visible until a replacement is actually available, eliminating the
 * address/blank/address oscillation seen during fast travel.</p>
 */
public final class ClientLocationLabelManager {
   private static final int CACHE_LIMIT = 256;
   private static final double EARTH_RADIUS_METERS = 6371008.8;
   private static final long MIN_NETWORK_INTERVAL_NANOS = 1_500_000_000L;
   private static final long MIN_HUD_EVALUATION_NANOS = 500_000_000L;
   private static final long MIN_FAILURE_RETRY_NANOS = 6_000_000_000L;
   private static final long MAX_FAILURE_RETRY_NANOS = 60_000_000_000L;
   private static final long BASELINE_UPGRADE_RETRY_NANOS = 30_000_000_000L;
   private static final long PROGRESSIVE_SETTLE_NANOS = 250_000_000L;

   private final ReverseGeocoder geocoder;
   private final AddressNormalizer normalizer = new AddressNormalizer();
   private final Object laneLock = new Object();
   private final Map<Long, CachedAddress> cache = new LinkedHashMap<>(CACHE_LIMIT, 0.75F, true) {
      @Override protected boolean removeEldestEntry(Map.Entry<Long, CachedAddress> eldest) { return this.size() > CACHE_LIMIT; }
   };
   private final AtomicLong lifecycle = new AtomicLong();

   private volatile AddressLabel current = AddressLabel.empty();
   private volatile double currentLatitude = Double.NaN;
   private volatile double currentLongitude = Double.NaN;
   private volatile String currentLocaleTag = "";
   private volatile CompletableFuture<?> inFlight;
   private volatile RequestPoint activePoint;
   private volatile RequestPoint queuedPoint;
   private volatile RequestPoint latestPoint;
   private volatile long lastRequestNanos;
   private volatile double lastRequestLatitude = Double.NaN;
   private volatile double lastRequestLongitude = Double.NaN;
   private volatile String lastRequestLocaleTag = "";
   private volatile int consecutiveFailures;
   private volatile long precisionRetryIssuedKey = Long.MIN_VALUE;
   private volatile boolean suspended;
   private volatile double estimatedSpeedMetersPerSecond;
   private volatile double lastObservedLatitude = Double.NaN;
   private volatile double lastObservedLongitude = Double.NaN;
   private volatile long lastObservedNanos;
   private volatile long lastEvaluationNanos;
   private volatile double lastEvaluationLatitude = Double.NaN;
   private volatile double lastEvaluationLongitude = Double.NaN;
   private AddressLabel pendingProgressive = AddressLabel.empty();
   private RequestPoint pendingProgressivePoint;
   private long pendingProgressiveGeneration = Long.MIN_VALUE;
   private boolean progressiveFlushScheduled;

   public ClientLocationLabelManager() { this(new GatewayFirstReverseGeocoder()); }

   /** Player-visible maintenance hook for successful online place-label cache entries. */
   public static void clearPersistentPlaceCache() { PersistentPlaceCache.INSTANCE.clear(); }

   public static int persistentPlaceCacheEntries() { return PersistentPlaceCache.INSTANCE.size(); }
   public ClientLocationLabelManager(ReverseGeocoder geocoder) { this.geocoder = Objects.requireNonNull(geocoder, "geocoder"); }

   public AddressLabel updateAndGet(ClientGeoState.GeoPoint point, TellusMinimapSettings settings) {
      if (point == null) return this.current;
      if (settings == null || !ClientMinimapState.geocodingEnabled()) return this.suspend(point);
      this.suspended = false;
      long now = System.nanoTime();
      if (this.lastEvaluationNanos > 0L
         && now - this.lastEvaluationNanos < MIN_HUD_EVALUATION_NANOS
         && !Double.isNaN(this.lastEvaluationLatitude)
         && distanceMeters(this.lastEvaluationLatitude, this.lastEvaluationLongitude, point.latitude(), point.longitude()) < 25.0) {
         return this.current;
      }
      this.lastEvaluationNanos = now;
      this.lastEvaluationLatitude = point.latitude();
      this.lastEvaluationLongitude = point.longitude();
      this.observeSpeed(point, now);
      Locale locale = currentGameLocale();
      String localeTag = localeTag(locale);
      this.latestPoint = new RequestPoint(point.latitude(), point.longitude(), locale);

      double reuseDistance = Math.max(25.0, settings.addressUpdateDistanceMeters());
      CachedAddress cached = this.nearestCached(point.latitude(), point.longitude(), locale, reuseDistance);
      if (cached != null) {
         this.setCurrent(cached.label(), cached.latitude(), cached.longitude());
         this.currentLocaleTag = localeTag(cached.locale());
         this.consecutiveFailures = 0;
      } else if (!this.current.hasAddress()) {
         // Phase49 stale-while-revalidate: show only labels that were previously resolved online,
         // then refresh in the normal network lane. This is not an offline gazetteer.
         PersistentPlaceCache.Match disk = PersistentPlaceCache.INSTANCE.nearest(
            point.latitude(), point.longitude(), locale, Math.max(reuseDistance, 600.0)
         );
         if (disk != null && disk.label().hasAddress()) {
            this.setCurrent(disk.label(), disk.latitude(), disk.longitude());
            this.currentLocaleTag = localeTag(locale);
            this.publishIdentity(disk.latitude(), disk.longitude(), locale, disk.label());
         }
      }

      if (this.needsNewLookup(point, settings, now)) {
         this.queueOrStart(new RequestPoint(point.latitude(), point.longitude(), locale), settings, now);
      }

      // The HUD state is place-name-only. Unknown/unresolved locations are represented as EMPTY;
      // coordinates belong to the map/coordinate UI and are never injected into the place label.
      return this.current;
   }

   /** Return the current label only when it belongs to the requested map area. */
   public AddressLabel currentIfNear(ClientGeoState.GeoPoint point, double maxDistanceMeters) {
      if (point == null || !this.current.hasAddress() || Double.isNaN(this.currentLatitude) || Double.isNaN(this.currentLongitude)) {
         return AddressLabel.empty();
      }
      double maxDistance = Math.max(1.0, maxDistanceMeters);
      return distanceMeters(this.currentLatitude, this.currentLongitude, point.latitude(), point.longitude()) <= maxDistance
         ? this.current : AddressLabel.empty();
   }


   /** Shares the already chosen visible place identity with the encyclopedia for this coordinate. */
   public void shareCurrentIdentity(ClientGeoState.GeoPoint point, double maxDistanceMeters) {
      AddressLabel label = this.currentIfNear(point, maxDistanceMeters);
      if (point == null || label == null || !label.hasAddress()) return;
      // The label is owned by the coordinate where it was resolved, not the current cursor/marker.
      // Publishing it at the new coordinate made nearby selections inherit the previous place.
      PlaceIdentityStore.get().put(this.currentLatitude, this.currentLongitude, this.currentLocaleTag, label);
   }

   public AddressLabel suspend(ClientGeoState.GeoPoint point) {
      if (!this.suspended) {
         this.suspended = true;
         this.cancelLane();
         this.lastRequestNanos = 0L;
         this.consecutiveFailures = 0;
      }
      this.setCurrent(AddressLabel.empty(), Double.NaN, Double.NaN);
      return AddressLabel.empty();
   }


   public void clear() {
      this.suspended = false;
      this.cancelLane();
      this.setCurrent(AddressLabel.empty(), Double.NaN, Double.NaN);
      this.lastRequestNanos = 0L;
      this.lastRequestLatitude = this.lastRequestLongitude = Double.NaN;
      this.lastRequestLocaleTag = "";
      this.currentLocaleTag = "";
      this.lastObservedLatitude = this.lastObservedLongitude = Double.NaN;
      this.lastObservedNanos = 0L;
      this.lastEvaluationNanos = 0L;
      this.lastEvaluationLatitude = this.lastEvaluationLongitude = Double.NaN;
      this.estimatedSpeedMetersPerSecond = 0.0;
      this.consecutiveFailures = 0;
      this.precisionRetryIssuedKey = Long.MIN_VALUE;
      synchronized (this.cache) { this.cache.clear(); }
   }

   private void cancelLane() {
      this.lifecycle.incrementAndGet();
      CompletableFuture<?> future;
      synchronized (this.laneLock) {
         future = this.inFlight; this.inFlight = null; this.activePoint = null; this.queuedPoint = null; this.latestPoint = null;
         this.pendingProgressive = AddressLabel.empty(); this.pendingProgressivePoint = null;
         this.pendingProgressiveGeneration = Long.MIN_VALUE; this.progressiveFlushScheduled = false;
      }
      if (future != null && !future.isDone()) future.cancel(true);
      this.geocoder.cancelActiveRequests();
   }

   private boolean needsNewLookup(ClientGeoState.GeoPoint point, TellusMinimapSettings settings, long now) {
      double triggerDistance = effectiveTriggerDistance(settings.addressUpdateDistanceMeters(), this.estimatedSpeedMetersPerSecond);
      if (Double.isNaN(this.lastRequestLatitude) || Double.isNaN(this.lastRequestLongitude)) return true;
      if (!localeTag(currentGameLocale()).equals(this.lastRequestLocaleTag)) return true;
      double moved = distanceMeters(this.lastRequestLatitude, this.lastRequestLongitude, point.latitude(), point.longitude());
      if (moved >= triggerDistance) return true;
      if (this.consecutiveFailures > 0 && now - this.lastRequestNanos >= failureRetryDelayNanos(this.consecutiveFailures)) return true;
      // A shallow online result is not the final precision target. Periodically retry so a
      // country/state/city response can upgrade to the requested county/district-like label.
      if (needsPrecisionUpgrade(this.current)
         && now - this.lastRequestNanos >= BASELINE_UPGRADE_RETRY_NANOS) {
         long key = cacheKey(new RequestPoint(point.latitude(), point.longitude(), currentGameLocale()));
         // A provider/data model that genuinely has no admin3 must not trigger a permanent 30-second
         // polling loop. Give each small location bucket one delayed precision retry, then wait for
         // real movement/locale change before trying again.
         if (this.precisionRetryIssuedKey != key) {
            this.precisionRetryIssuedKey = key;
            return true;
         }
      }
      return !this.current.hasAddress() && now - this.lastRequestNanos >= effectiveIntervalNanos(settings, this.estimatedSpeedMetersPerSecond);
   }

   private static boolean needsPrecisionUpgrade(AddressLabel label) {
      if (label == null || !label.hasAddress()) return false;
      // A result that has not reached the lowest stable admin slot is deliberately retried in
      // the background so a shallow online country/state/city response does not become permanent.
      return label.level3().isBlank();
   }

   private void queueOrStart(RequestPoint point, TellusMinimapSettings settings, long now) {
      synchronized (this.laneLock) {
         if (this.inFlight != null && !this.inFlight.isDone()) {
            this.queuedPoint = point; // coalesce: only newest point matters
            return;
         }
         long interval = this.consecutiveFailures > 0
            ? Math.max(effectiveIntervalNanos(settings, this.estimatedSpeedMetersPerSecond), failureRetryDelayNanos(this.consecutiveFailures))
            : effectiveIntervalNanos(settings, this.estimatedSpeedMetersPerSecond);
         if (now - this.lastRequestNanos < Math.max(MIN_NETWORK_INTERVAL_NANOS, interval)) {
            this.queuedPoint = point;
            return;
         }
         this.startRequestLocked(point, settings, now);
      }
   }

   private void startRequestLocked(RequestPoint point, TellusMinimapSettings settings, long now) {
      this.lastRequestNanos = now;
      this.lastRequestLatitude = point.latitude(); this.lastRequestLongitude = point.longitude();
      this.lastRequestLocaleTag = localeTag(point.locale());
      this.activePoint = point; this.queuedPoint = null;
      long generation = this.lifecycle.get();
      // HUD place-name resolution must stay on the reverse-geocoding lane. Falling back to the
      // encyclopedia here caused normal player movement to launch expensive Baike/Wikipedia
      // requests and could exhaust regional provider limits before the user opened a knowledge UI.
      CompletableFuture<ReverseGeocoder.Result> rawLookup;
      if (this.geocoder instanceof GatewayFirstReverseGeocoder progressive) {
         rawLookup = progressive.reverseProgressive(
            point.latitude(), point.longitude(), point.locale(),
            result -> this.acceptProgressiveResult(generation, point, settings, result)
         );
      } else {
         rawLookup = this.geocoder.reverse(point.latitude(), point.longitude(), point.locale());
      }
      CompletableFuture<AddressLabel> lookup = rawLookup
         .thenApply(result -> this.normalizer.normalize(result, point.latitude(), point.longitude()))
         .exceptionally(error -> AddressLabel.empty());
      this.inFlight = lookup.whenComplete((label, error) -> this.finishRequest(generation, point, settings, label, error));
   }

   /**
    * Provider progress is collected for a short settle window before it becomes presentation state.
    * Several fast sources may finish within the same quarter second; only the best compatible
    * candidate is published, so the HUD never exposes the provider race itself.
    */
   private void acceptProgressiveResult(
      long generation,
      RequestPoint requestPoint,
      TellusMinimapSettings settings,
      ReverseGeocoder.Result result
   ) {
      if (generation != this.lifecycle.get() || this.suspended || result == null) return;
      AddressLabel candidate = this.normalizer.normalize(result, requestPoint.latitude(), requestPoint.longitude());
      if (!candidate.hasAddress() || !this.isRequestStillRelevant(requestPoint, settings)) return;

      synchronized (this.laneLock) {
         if (generation != this.lifecycle.get() || this.suspended) return;
         if (this.pendingProgressivePoint == null || this.pendingProgressiveGeneration != generation
            || distanceMeters(this.pendingProgressivePoint.latitude(), this.pendingProgressivePoint.longitude(),
               requestPoint.latitude(), requestPoint.longitude()) > 5.0) {
            this.pendingProgressive = candidate;
            this.pendingProgressivePoint = requestPoint;
            this.pendingProgressiveGeneration = generation;
         } else if (preferLabel(candidate, this.pendingProgressive)) {
            this.pendingProgressive = candidate;
         }
         if (this.progressiveFlushScheduled) return;
         this.progressiveFlushScheduled = true;
      }

      CompletableFuture.delayedExecutor(PROGRESSIVE_SETTLE_NANOS, java.util.concurrent.TimeUnit.NANOSECONDS).execute(() ->
         Minecraft.getInstance().execute(() -> this.flushProgressiveResult(generation, settings))
      );
   }

   private void flushProgressiveResult(long generation, TellusMinimapSettings settings) {
      AddressLabel candidate;
      RequestPoint point;
      synchronized (this.laneLock) {
         this.progressiveFlushScheduled = false;
         if (generation != this.lifecycle.get() || this.suspended || this.pendingProgressiveGeneration != generation) return;
         candidate = this.pendingProgressive;
         point = this.pendingProgressivePoint;
         this.pendingProgressive = AddressLabel.empty();
         this.pendingProgressivePoint = null;
         this.pendingProgressiveGeneration = Long.MIN_VALUE;
      }
      if (point == null || candidate == null || !candidate.hasAddress() || !this.isRequestStillRelevant(point, settings)) return;
      this.consecutiveFailures = 0;
      this.remember(point, candidate);
      boolean sameRequestPoint = this.currentMatches(point);
      if (!sameRequestPoint || !this.current.hasAddress()
         || (compatibleHierarchy(this.current, candidate) && preferLabel(candidate, this.current))) {
         this.setCurrent(candidate, point.latitude(), point.longitude());
         this.currentLocaleTag = localeTag(point.locale());
         this.publishIdentity(point.latitude(), point.longitude(), point.locale(), candidate);
      }
   }

   private void remember(RequestPoint point, AddressLabel label) {
      synchronized (this.cache) {
         CachedAddress existing = this.cache.get(cacheKey(point));
         if (existing == null || preferLabel(label, existing.label())) {
            this.cache.put(cacheKey(point), new CachedAddress(point.latitude(), point.longitude(), point.locale(), label));
            PersistentPlaceCache.INSTANCE.put(point.latitude(), point.longitude(), point.locale(), label);
         }
      }
   }

   private void finishRequest(long generation, RequestPoint requestPoint, TellusMinimapSettings settings, AddressLabel label, Throwable error) {
      if (generation != this.lifecycle.get()) return;
      AddressLabel safe = error == null && label != null ? label : AddressLabel.empty();
      if (safe.hasAddress()) {
         this.consecutiveFailures = 0;
         synchronized (this.laneLock) {
            if (this.pendingProgressiveGeneration == generation) {
               this.pendingProgressive = AddressLabel.empty();
               this.pendingProgressivePoint = null;
               this.pendingProgressiveGeneration = Long.MIN_VALUE;
            }
         }
         this.remember(requestPoint, safe);
         if (this.isRequestStillRelevant(requestPoint, settings)) {
            boolean sameRequestPoint = this.currentMatches(requestPoint);
            if (!sameRequestPoint || !this.current.hasAddress()
               || (compatibleHierarchy(this.current, safe) && preferLabel(safe, this.current))) {
               this.setCurrent(safe, requestPoint.latitude(), requestPoint.longitude());
               this.currentLocaleTag = localeTag(requestPoint.locale());
               this.publishIdentity(requestPoint.latitude(), requestPoint.longitude(), requestPoint.locale(), safe);
            }
         }
      } else {
         this.consecutiveFailures = Math.min(8, this.consecutiveFailures + 1);
         // Fail-soft semantics: keep the last valid online place name. A failed precision pass must
         // never erase the fast/legacy result that already made the HUD useful.
      }

      synchronized (this.laneLock) {
         this.inFlight = null; this.activePoint = null;
         RequestPoint pending = this.queuedPoint;
         if (pending == null || this.suspended || generation != this.lifecycle.get()) return;
         long now = System.nanoTime();
         long minDelay = this.consecutiveFailures > 0 ? failureRetryDelayNanos(this.consecutiveFailures) : MIN_NETWORK_INTERVAL_NANOS;
         if (now - this.lastRequestNanos >= minDelay) this.startRequestLocked(pending, settings, now);
      }
   }

   private boolean isRequestStillRelevant(RequestPoint requestPoint, TellusMinimapSettings settings) {
      RequestPoint latest = this.latestPoint;
      if (latest == null) return true;
      // Never resurrect a result from a previous district after teleport/fast travel. This guards
      // promotion only; unlike phase40's old fail-closed path it does not blank the current HUD.
      double acceptance = Math.min(750.0, Math.max(100.0, settings.addressUpdateDistanceMeters() * 2.0));
      return localeTag(requestPoint.locale()).equals(localeTag(latest.locale()))
         && distanceMeters(requestPoint.latitude(), requestPoint.longitude(), latest.latitude(), latest.longitude()) <= acceptance;
   }

   private boolean currentMatches(RequestPoint point) {
      return this.current.hasAddress()
         && !Double.isNaN(this.currentLatitude)
         && !Double.isNaN(this.currentLongitude)
         && localeTag(point.locale()).equals(this.currentLocaleTag)
         && distanceMeters(this.currentLatitude, this.currentLongitude, point.latitude(), point.longitude()) <= 5.0;
   }

   private static boolean preferLabel(AddressLabel candidate, AddressLabel current) {
      if (candidate == null || !candidate.hasAddress()) return false;
      if (current == null || !current.hasAddress()) return true;
      int candidateQuality = labelQuality(candidate);
      int currentQuality = labelQuality(current);
      String nextProvider = candidate.provider().toLowerCase(Locale.ROOT);
      String oldProvider = current.provider().toLowerCase(Locale.ROOT);

      if (candidateQuality != currentQuality) return candidateQuality > currentQuality;
      boolean repair = nextProvider.startsWith("nominatim") && oldProvider.startsWith("photon");
      return repair && !candidate.minimapText().equals(current.minimapText());
   }


   private static boolean compatibleHierarchy(AddressLabel a, AddressLabel b) {
      if (a == null || b == null || !a.hasAddress() || !b.hasAddress()) return true;
      if (!a.country().isBlank() && !b.country().isBlank() && !sameLevel(a.country(), b.country())) return false;
      if (!a.level1().isBlank() && !b.level1().isBlank() && !sameLevel(a.level1(), b.level1())) return false;
      if (!a.level2().isBlank() && !b.level2().isBlank() && !sameLevel(a.level2(), b.level2())) return false;
      return true;
   }

   private static boolean sameLevel(String a, String b) {
      String left = a == null ? "" : a.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s._-]+", "");
      String right = b == null ? "" : b.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s._-]+", "");
      return left.equals(right) || (!left.isBlank() && !right.isBlank() && (left.contains(right) || right.contains(left)));
   }

   private void publishIdentity(double latitude, double longitude, Locale locale, AddressLabel label) {
      PlaceIdentityStore.get().put(latitude, longitude, localeTag(locale), label);
   }

   private static int labelQuality(AddressLabel label) {
      if (label == null || !label.hasAddress()) return 0;
      int depth = !label.level3().isBlank() ? 4
         : !label.level2().isBlank() ? 3
         : !label.level1().isBlank() ? 2
         : !label.country().isBlank() ? 1 : 1;
      int completeness = 0;
      if (!label.country().isBlank()) completeness++;
      if (!label.level1().isBlank()) completeness++;
      if (!label.level2().isBlank()) completeness++;
      if (!label.level3().isBlank()) completeness++;
      // Depth dominates; completeness only breaks ties so a refined hierarchy can enrich the
      // large-map breadcrumb without allowing a shallower result to overwrite a deeper HUD label.
      return depth * 100 + completeness;
   }

   private CachedAddress nearestCached(double latitude, double longitude, Locale locale, double maxDistance) {
      CachedAddress best = null; double bestDistance = maxDistance;
      synchronized (this.cache) {
         for (CachedAddress cached : this.cache.values()) {
            if (!localeTag(cached.locale()).equals(localeTag(locale)) || !cached.label().hasAddress()) continue;
            double distance = distanceMeters(cached.latitude(), cached.longitude(), latitude, longitude);
            if (distance <= bestDistance) { best = cached; bestDistance = distance; }
         }
      }
      return best;
   }

   private void observeSpeed(ClientGeoState.GeoPoint point, long now) {
      if (this.lastObservedNanos > 0L && !Double.isNaN(this.lastObservedLatitude) && !Double.isNaN(this.lastObservedLongitude)) {
         double seconds = Math.max(0.001, (now - this.lastObservedNanos) / 1_000_000_000.0);
         double instant = distanceMeters(this.lastObservedLatitude, this.lastObservedLongitude, point.latitude(), point.longitude()) / seconds;
         if (Double.isFinite(instant)) this.estimatedSpeedMetersPerSecond = this.estimatedSpeedMetersPerSecond * 0.75 + Math.min(200000.0, instant) * 0.25;
      }
      this.lastObservedLatitude = point.latitude(); this.lastObservedLongitude = point.longitude(); this.lastObservedNanos = now;
   }

   private void setCurrent(AddressLabel label, double latitude, double longitude) {
      this.current = label == null ? AddressLabel.empty() : label;
      this.currentLatitude = latitude;
      this.currentLongitude = longitude;
      if (!this.current.hasAddress()) this.currentLocaleTag = "";
   }
   private static double effectiveTriggerDistance(double configured, double speed) {
      return Math.max(Math.max(25.0, configured), Math.min(10000.0, Math.max(0.0, speed) * 1.4));
   }
   private static long effectiveIntervalNanos(TellusMinimapSettings settings, double speed) {
      long base = Math.max(1_000_000_000L, settings.addressUpdateSeconds() * 1_000_000_000L);
      long adaptive = speed > 1000 ? 2_000_000_000L : speed > 250 ? 4_000_000_000L : speed > 50 ? 7_000_000_000L : base;
      return Math.min(base, adaptive);
   }
   private static long failureRetryDelayNanos(int failures) {
      int exponent = Math.max(0, Math.min(3, failures - 1)); return Math.min(MAX_FAILURE_RETRY_NANOS, MIN_FAILURE_RETRY_NANOS << exponent);
   }
   private static long cacheKey(RequestPoint point) {
      long lat = Math.round((point.latitude() + 90.0) * 1000.0), lon = Math.round((point.longitude() + 180.0) * 1000.0);
      return (lat << 22) ^ lon ^ (long)localeTag(point.locale()).hashCode() << 32;
   }
   private static String localeTag(Locale locale) {
      Locale safe = locale == null ? Locale.getDefault() : locale;
      String tag = safe.toLanguageTag();
      return tag == null ? "" : tag.toLowerCase(Locale.ROOT);
   }

   private static Locale currentGameLocale() {
      Minecraft minecraft = Minecraft.getInstance();
      if (minecraft != null && minecraft.getLanguageManager() != null) {
         String selected = minecraft.getLanguageManager().getSelected();
         if (selected != null && !selected.isBlank()) {
            Locale locale = Locale.forLanguageTag(selected.replace('_','-')); if (!locale.getLanguage().isBlank()) return locale;
         }
      }
      return Locale.getDefault();
   }
   private static double distanceMeters(double latA,double lonA,double latB,double lonB) {
      double aLat=Math.toRadians(latA),bLat=Math.toRadians(latB),dLat=Math.toRadians(latB-latA),dLon=Math.toRadians(lonB-lonA);
      double sinLat=Math.sin(dLat/2),sinLon=Math.sin(dLon/2);
      double h=sinLat*sinLat+Math.cos(aLat)*Math.cos(bLat)*sinLon*sinLon;
      return 2*EARTH_RADIUS_METERS*Math.atan2(Math.sqrt(h),Math.sqrt(Math.max(0,1-h)));
   }

   private record RequestPoint(double latitude,double longitude,Locale locale) {}
   private record CachedAddress(double latitude,double longitude,Locale locale,AddressLabel label) {}
}
