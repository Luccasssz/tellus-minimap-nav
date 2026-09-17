package com.yucareux.tellusminimap.client.widget.map;

import com.yucareux.tellusminimap.diagnostics.DataSourceOutcome;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLException;

/**
 * Owns retry, stale, failure-classification and provider circuit-breaker state for map tiles.
 *
 * <p>This is a behavior-preserving extraction from {@link SlippyMapTileCache}. In particular,
 * a tile deferred only because the provider circuit is open is not counted as failed unless a
 * stale tile is actually served; that distinction is intentional and matches the legacy state
 * machine.</p>
 */
final class TileFailurePolicy {
   private final Set<SlippyMapTilePos> failedTiles = ConcurrentHashMap.newKeySet();
   private final Set<SlippyMapTilePos> staleTiles = ConcurrentHashMap.newKeySet();
   private final ConcurrentHashMap<SlippyMapTilePos, Long> retryAfterNanos = new ConcurrentHashMap<>();
   private final AtomicInteger consecutiveNetworkFailures = new AtomicInteger();
   private volatile long circuitOpenUntilNanos;

   int failedCount() {
      return this.failedTiles.size();
   }

   boolean isStale(SlippyMapTilePos pos) {
      return this.staleTiles.contains(pos);
   }

   boolean retryAllowed(SlippyMapTilePos pos) {
      Long retryAt = this.retryAfterNanos.get(pos);
      if (retryAt == null) return true;
      if (System.nanoTime() >= retryAt) {
         this.retryAfterNanos.remove(pos, retryAt);
         return true;
      }
      return false;
   }

   boolean circuitOpen() {
      return System.nanoTime() < this.circuitOpenUntilNanos;
   }

   void deferForOpenCircuit(SlippyMapTilePos pos) {
      this.retryAfterNanos.put(
         pos,
         Math.max(System.nanoTime() + TimeUnit.SECONDS.toNanos(1), this.circuitOpenUntilNanos)
      );
   }

   void noteNetworkSuccess() {
      this.consecutiveNetworkFailures.set(0);
      this.circuitOpenUntilNanos = 0L;
   }

   /**
    * Records a failed tile load and returns the circuit-open duration in seconds when this failure
    * trips the breaker, otherwise {@code 0}.
    */
   int noteLoadFailure(SlippyMapTilePos pos, Throwable failure) {
      this.failedTiles.add(pos);
      int retrySeconds = intProperty("tellusminimap.map.failedTileRetrySeconds", 30, 5, 1800);
      this.retryAfterNanos.put(pos, System.nanoTime() + TimeUnit.SECONDS.toNanos(retrySeconds));
      if (!shouldTripCircuit(failure)) return 0;

      int threshold = intProperty("tellusminimap.map.circuitBreakerFailures", 3, 1, 20);
      if (this.consecutiveNetworkFailures.incrementAndGet() < threshold) return 0;

      int seconds = intProperty("tellusminimap.map.circuitBreakerSeconds", 45, 5, 600);
      this.circuitOpenUntilNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
      this.consecutiveNetworkFailures.set(0);
      return seconds;
   }

   void noteStaleServed(SlippyMapTilePos pos) {
      this.staleTiles.add(pos);
      this.failedTiles.add(pos);
      int retrySeconds = intProperty("tellusminimap.map.failedTileRetrySeconds", 30, 5, 1800);
      this.retryAfterNanos.putIfAbsent(pos, System.nanoTime() + TimeUnit.SECONDS.toNanos(retrySeconds));
   }

   void clearTile(SlippyMapTilePos pos) {
      this.failedTiles.remove(pos);
      this.staleTiles.remove(pos);
      this.retryAfterNanos.remove(pos);
   }

   List<SlippyMapTilePos> failedTilesSnapshot() {
      return List.copyOf(this.failedTiles);
   }

   void clearFailedTiles(Collection<SlippyMapTilePos> positions) {
      this.failedTiles.removeAll(positions);
      this.staleTiles.removeAll(positions);
      for (SlippyMapTilePos pos : positions) this.retryAfterNanos.remove(pos);
   }

   void resetCircuit() {
      this.circuitOpenUntilNanos = 0L;
      this.consecutiveNetworkFailures.set(0);
   }

   void resetAll() {
      this.clearTileStates();
      this.resetCircuit();
   }

   void clearTileStates() {
      this.failedTiles.clear();
      this.staleTiles.clear();
      this.retryAfterNanos.clear();
   }

   static DataSourceOutcome classifyOutcome(Throwable failure) {
      Throwable cursor = failure;
      while (cursor != null && cursor.getCause() != cursor) {
         if (cursor instanceof TileHttpClient.HttpStatusException status) {
            int code = status.status();
            if (code == 401 || code == 403) return DataSourceOutcome.AUTH_REQUIRED;
            if (code == 429) return DataSourceOutcome.RATE_LIMITED;
            return DataSourceOutcome.HTTP_ERROR;
         }
         if (cursor instanceof SocketTimeoutException) return DataSourceOutcome.TIMEOUT;
         if (cursor instanceof UnknownHostException || cursor instanceof ConnectException
            || cursor instanceof NoRouteToHostException || cursor instanceof SocketException
            || cursor instanceof SSLException) return DataSourceOutcome.UNAVAILABLE;
         cursor = cursor.getCause();
      }
      return failure instanceof IOException ? DataSourceOutcome.IO_ERROR : DataSourceOutcome.FAILED;
   }

   static boolean shouldTripCircuit(Throwable failure) {
      Throwable cursor = failure;
      while (cursor != null && cursor.getCause() != cursor) {
         if (cursor instanceof TileHttpClient.HttpStatusException status) {
            int code = status.status();
            return code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
         }
         if (cursor instanceof SocketTimeoutException || cursor instanceof UnknownHostException
            || cursor instanceof ConnectException || cursor instanceof NoRouteToHostException
            || cursor instanceof SocketException || cursor instanceof SSLException) return true;
         cursor = cursor.getCause();
      }
      return false;
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }
}
