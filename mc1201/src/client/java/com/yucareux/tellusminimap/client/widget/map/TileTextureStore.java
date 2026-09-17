package com.yucareux.tellusminimap.client.widget.map;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.yucareux.tellusminimap.client.runtime.ClientResourceBudget;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/**
 * Owns the in-memory tile cache and the CPU/GPU lifecycle of entries evicted from it.
 * Download scheduling and failure state remain outside this store and are notified through
 * the eviction hook so those subsystems can cancel/forget state for the removed position.
 */
final class TileTextureStore {
   static final int MAX_TILE_DIMENSION = 512;
   static final int ESTIMATED_TILE_BYTES = MAX_TILE_DIMENSION * MAX_TILE_DIMENSION * 4;

   private final int tileBudget;
   private final Cache<SlippyMapTilePos, SlippyMapTile> tiles;
   private final AtomicLong cacheHits = new AtomicLong();
   private final AtomicLong cacheMisses = new AtomicLong();
   private final Object creationLock = new Object();

   TileTextureStore(Consumer<SlippyMapTilePos> evictionHook) {
      Consumer<SlippyMapTilePos> safeEvictionHook = Objects.requireNonNull(evictionHook, "evictionHook");
      ClientResourceBudget.Budget resourceBudget = ClientResourceBudget.current();
      int configuredMax = intProperty("tellusminimap.map.maxTiles", resourceBudget.maxTiles(), 64, 8192);
      int cpuMiB = intProperty("tellusminimap.map.cpuBudgetMiB", resourceBudget.tileCpuMiB(), 16, 4096);
      int gpuMiB = intProperty("tellusminimap.map.gpuBudgetMiB", resourceBudget.tileGpuMiB(), 16, 4096);
      int budgetByMemory = Math.max(32, Math.min(cpuMiB, gpuMiB) * 1024 * 1024 / ESTIMATED_TILE_BYTES);
      this.tileBudget = Math.min(configuredMax, budgetByMemory);
      this.tiles = CacheBuilder.<SlippyMapTilePos, SlippyMapTile>newBuilder()
         .maximumSize(this.tileBudget)
         .recordStats()
         .removalListener(notification -> {
            SlippyMapTilePos pos = (SlippyMapTilePos)notification.getKey();
            if (pos != null) safeEvictionHook.accept(pos);
            SlippyMapTile tile = (SlippyMapTile)notification.getValue();
            if (tile != null) deleteTile(tile);
         })
         .build();
   }

   Access getOrCreate(SlippyMapTilePos pos, Consumer<SlippyMapTile> onCreated) {
      Objects.requireNonNull(pos, "pos");
      Consumer<SlippyMapTile> safeOnCreated = Objects.requireNonNull(onCreated, "onCreated");
      SlippyMapTile existing = this.tiles.getIfPresent(pos);
      if (existing != null) {
         this.cacheHits.incrementAndGet();
         return new Access(existing, AccessKind.HIT);
      }

      this.cacheMisses.incrementAndGet();
      synchronized (this.creationLock) {
         existing = this.tiles.getIfPresent(pos);
         if (existing != null) return new Access(existing, AccessKind.MISS_RACED);
         SlippyMapTile tile = new SlippyMapTile(pos);
         this.tiles.put(pos, tile);
         // Keep creation and initial-load submission serialized exactly as the former backend did.
         safeOnCreated.accept(tile);
         return new Access(tile, AccessKind.MISS_CREATED);
      }
   }

   void clear() {
      this.tiles.invalidateAll();
      this.tiles.cleanUp();
   }

   void invalidateAll(Iterable<SlippyMapTilePos> positions) {
      this.tiles.invalidateAll(positions);
      this.tiles.cleanUp();
   }

   long size() { return this.tiles.size(); }
   long cacheHits() { return this.cacheHits.get(); }
   long cacheMisses() { return this.cacheMisses.get(); }
   int tileBudget() { return this.tileBudget; }

   long readyCount() {
      return this.tiles.asMap().values().stream().filter(SlippyMapTile::isUploaded).count();
   }

   long pendingDecodedCount() {
      return this.tiles.asMap().values().stream().filter(SlippyMapTile::hasDecodedImage).count();
   }

   private static void deleteTile(SlippyMapTile tile) {
      Minecraft minecraft = Minecraft.getInstance();
      if (minecraft != null) minecraft.execute(tile::delete); else tile.delete();
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }

   record Access(SlippyMapTile tile, AccessKind kind) {
      boolean isHit() { return this.kind == AccessKind.HIT; }
      boolean isCreated() { return this.kind == AccessKind.MISS_CREATED; }
   }

   private enum AccessKind { HIT, MISS_CREATED, MISS_RACED }
}
