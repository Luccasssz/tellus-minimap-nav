package com.yucareux.tellusminimap.client.widget.map;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.yucareux.tellusminimap.client.map.MapApiKeyStore;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.client.map.MapTileProviders;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * A lightweight lease over a process-wide provider cache. Network work is globally bounded and is
 * cancelled immediately when no map is visible, while completed CPU/GPU cache entries remain warm
 * for a short grace period.
 */
public final class SlippyMapTileCache {
   private static final ConcurrentHashMap<TileBackend.Key, TileBackend> BACKENDS = new ConcurrentHashMap<>();
   private static final ScheduledThreadPoolExecutor REAPER = createReaper();
   private static final AtomicLong VIEWPORT_IDS = new AtomicLong();
   private final TileBackend backend;
   private final long viewportId = VIEWPORT_IDS.incrementAndGet();
   private volatile boolean released;

   public SlippyMapTileCache() { this(MapTileProviders.DEFAULT, ""); }
   public SlippyMapTileCache(MapTileProvider provider) {
      this(provider, provider == null || provider.apiKeyConfigName().isBlank()
         ? "" : MapApiKeyStore.resolve(provider.apiKeyConfigName()));
   }

   public SlippyMapTileCache(MapTileProvider provider, String apiKey) {
      MapTileProvider safeProvider = Objects.requireNonNullElse(provider, MapTileProviders.DEFAULT);
      String safeKey = Objects.requireNonNullElse(apiKey, "");
      LocalDate observationDate = safeProvider.currentObservationDate();
      TileBackend.Key key = TileBackend.keyFor(safeProvider, safeKey, observationDate);
      this.backend = BACKENDS.compute(key, (ignored, current) -> {
         TileBackend result = current == null || current.closed()
            ? new TileBackend(key, safeProvider, safeKey, observationDate, diskCacheRoot(), REAPER, SlippyMapTileCache::expireIdleBackend)
            : current;
         result.acquire();
         return result;
      });
   }

   public MapTileProvider getProvider() { return this.backend.provider(); }
   public boolean isCurrentConfiguration() {
      MapTileProvider provider = this.backend.provider();
      String currentKey = provider.apiKeyConfigName().isBlank() ? "" : MapApiKeyStore.resolve(provider.apiKeyConfigName());
      return this.backend.key().equals(TileBackend.keyFor(provider, currentKey, provider.currentObservationDate()));
   }
   public SlippyMapTile getTile(SlippyMapTilePos pos) { return this.backend.getTile(pos); }
   public void updateViewport(List<SlippyMapTilePos> visibleTiles) {
      if (!this.released) this.backend.updateViewport(this.viewportId, visibleTiles);
   }
   public int failedTileCount() { return this.backend.failedTileCount(); }
   public CacheStats stats() { return this.backend.stats(); }
   public void reloadFailedTiles() { this.backend.reloadFailedTiles(); }

   public void shutdown() {
      if (this.released) return;
      this.released = true;
      this.backend.releaseViewport(this.viewportId);
      this.backend.release();
   }

   public static List<CacheStats> sharedStats() {
      return BACKENDS.values().stream().map(TileBackend::stats).toList();
   }

   public static void clearMemoryCaches() {
      BACKENDS.values().forEach(TileBackend::clearMemoryCache);
   }

   public static Path diskCacheRoot() {
      return RuntimePaths.gameDir().resolve("tellus-minimap/cache/map");
   }

   public static CompletableFuture<DiskCacheStats> diskStatsAsync() {
      return CompletableFuture.supplyAsync(() -> TileDiskCache.scan(diskCacheRoot()), REAPER);
   }

   public static CompletableFuture<DiskCacheStats> pruneDiskCacheAsync() {
      return CompletableFuture.supplyAsync(() -> TileDiskCache.prune(diskCacheRoot()), REAPER);
   }

   public static CompletableFuture<DiskCacheStats> clearDiskCacheAsync() {
      return CompletableFuture.supplyAsync(() -> TileDiskCache.clear(
         diskCacheRoot(), () -> BACKENDS.values().forEach(TileBackend::cancelActiveLoadsForDiskClear)
      ), REAPER);
   }

   public record DiskCacheStats(long tileFiles, long metadataFiles, long bytes) {
      public long totalFiles() { return this.tileFiles + this.metadataFiles; }
   }

   public record CacheStats(
      String providerId,
      int references,
      long cachedTiles,
      int loadingTiles,
      int failedTiles,
      long cacheHits,
      long cacheMisses,
      long downloadedBytes,
      long estimatedCpuBytes,
      long estimatedGpuBytes,
      int tileBudget
   ) {
      public double hitRate() {
         long total = this.cacheHits + this.cacheMisses;
         return total == 0 ? 0.0 : (double)this.cacheHits / total;
      }
   }

   private static void expireIdleBackend(TileBackend backend) {
      // Serialize expiry with constructor/acquire for the same backend key. A plain references==0
      // check followed by remove() can race a new lease at the exact idle deadline and close a
      // backend that was just reacquired.
      BACKENDS.computeIfPresent(backend.key(), (ignored, current) -> {
         if (current == backend && backend.referenceCount() == 0) {
            backend.close();
            return null;
         }
         return current;
      });
   }

   private static ScheduledThreadPoolExecutor createReaper() {
      ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(
         1,
         new ThreadFactoryBuilder().setDaemon(true).setNameFormat("tellus-minimap-map-cache-reaper-%d").build(),
         new ThreadPoolExecutor.AbortPolicy()
      );
      executor.setRemoveOnCancelPolicy(true);
      executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
      executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
      return executor;
   }
}
