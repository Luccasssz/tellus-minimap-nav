package com.yucareux.tellusminimap.client.widget.map;

import com.mojang.blaze3d.platform.NativeImage;
import com.yucareux.tellusminimap.TellusMinimap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Owns the on-disk map-tile cache lifecycle and its clear/write generation barrier.
 *
 * <p>This class deliberately does not own network cancellation. Callers provide the cancellation
 * hook used by {@link #clear(Path, Runnable)} so the disk-cache invariant stays centralized without
 * making storage depend on the tile scheduler.</p>
 */
final class TileDiskCache {
   private static final AtomicLong NEXT_PRUNE_NANOS = new AtomicLong();
   private static final Object CACHE_LOCK = new Object();
   private static final AtomicLong CACHE_EPOCH = new AtomicLong();
   private static final AtomicInteger CLEARING = new AtomicInteger();

   private TileDiskCache() {}

   static long epoch() {
      return CACHE_EPOCH.get();
   }

   static Path fetchedAtPath(Path path) {
      return path.resolveSibling(path.getFileName().toString() + ".fetched");
   }

   static boolean isFresh(Path path) {
      long maxAgeMillis = TimeUnit.DAYS.toMillis(intProperty("tellusminimap.map.tileFreshnessDays", 7, 1, 365));
      Path fetched = fetchedAtPath(path);
      try {
         long fetchedAt = Files.isRegularFile(fetched)
            ? Long.parseLong(Files.readString(fetched, StandardCharsets.US_ASCII).trim())
            : Files.getLastModifiedTime(path).toMillis();
         return System.currentTimeMillis() - fetchedAt <= maxAgeMillis;
      } catch (IOException | NumberFormatException ignored) {
         return false;
      }
   }

   static void write(Path path, NativeImage image, long diskEpoch) {
      synchronized (CACHE_LOCK) {
         if (CLEARING.get() > 0 || CACHE_EPOCH.get() != diskEpoch) return;
         try {
            Files.createDirectories(Objects.requireNonNull(path.getParent(), "cache parent"));
            image.writeToFile(path);
            if (CLEARING.get() > 0 || CACHE_EPOCH.get() != diskEpoch) {
               deleteEntry(path);
               return;
            }
            Files.writeString(fetchedAtPath(path), Long.toString(System.currentTimeMillis()), StandardCharsets.US_ASCII);
         } catch (IOException error) {
            TellusMinimap.LOGGER.debug("Failed to cache map tile {}", path, error);
         }
      }
   }

   static void deleteEntry(Path path) throws IOException {
      synchronized (CACHE_LOCK) {
         Files.deleteIfExists(path);
         Files.deleteIfExists(fetchedAtPath(path));
      }
   }

   static void schedulePrune(Path cacheRoot, ScheduledThreadPoolExecutor executor) {
      long now = System.nanoTime();
      long next = NEXT_PRUNE_NANOS.get();
      if (now < next) return;
      long interval = TimeUnit.MINUTES.toNanos(10);
      if (!NEXT_PRUNE_NANOS.compareAndSet(next, now + interval)) return;
      executor.execute(() -> pruneInternal(cacheRoot));
   }

   static SlippyMapTileCache.DiskCacheStats prune(Path cacheRoot) {
      pruneInternal(cacheRoot);
      return scan(cacheRoot);
   }

   private static void pruneInternal(Path cacheRoot) {
      if (cacheRoot == null || !Files.isDirectory(cacheRoot)) return;
      long maxBytes = intProperty("tellusminimap.map.diskCacheMiB", 1024, 128, 16384) * 1024L * 1024L;
      long maxAgeMillis = TimeUnit.DAYS.toMillis(intProperty("tellusminimap.map.diskCacheDays", 60, 1, 3650));
      long cutoff = System.currentTimeMillis() - maxAgeMillis;
      List<DiskEntry> entries = new ArrayList<>();
      long total = 0L;
      try (var paths = Files.walk(cacheRoot)) {
         for (Path path : paths.filter(Files::isRegularFile).toList()) {
            try {
               if (path.getFileName().toString().endsWith(".fetched")) continue;
               long modified = Files.getLastModifiedTime(path).toMillis();
               long size = Files.size(path);
               if (modified < cutoff) {
                  deleteEntry(path);
                  continue;
               }
               entries.add(new DiskEntry(path, modified, size));
               total += size;
            } catch (IOException ignored) {
            }
         }
      } catch (IOException error) {
         TellusMinimap.LOGGER.debug("Failed to scan minimap disk cache", error);
         return;
      }
      if (total <= maxBytes) return;
      entries.sort(Comparator.comparingLong(DiskEntry::modifiedMillis));
      long target = (long)(maxBytes * 0.90);
      for (DiskEntry entry : entries) {
         if (total <= target) break;
         try {
            boolean existed = Files.isRegularFile(entry.path());
            deleteEntry(entry.path());
            if (existed && !Files.exists(entry.path())) total -= entry.size();
         } catch (IOException ignored) {
         }
      }
   }

   static SlippyMapTileCache.DiskCacheStats scan(Path cacheRoot) {
      if (cacheRoot == null || !Files.isDirectory(cacheRoot)) return new SlippyMapTileCache.DiskCacheStats(0L, 0L, 0L);
      long tiles = 0L;
      long metadata = 0L;
      long bytes = 0L;
      try (var paths = Files.walk(cacheRoot)) {
         for (Path path : paths.filter(Files::isRegularFile).toList()) {
            try {
               bytes += Files.size(path);
               if (path.getFileName().toString().endsWith(".fetched")) metadata++; else tiles++;
            } catch (IOException ignored) {}
         }
      } catch (IOException error) {
         TellusMinimap.LOGGER.debug("Failed to inspect minimap disk cache {}", cacheRoot, error);
      }
      return new SlippyMapTileCache.DiskCacheStats(tiles, metadata, bytes);
   }

   static SlippyMapTileCache.DiskCacheStats clear(Path root, Runnable cancelActiveLoads) {
      synchronized (CACHE_LOCK) {
         CLEARING.incrementAndGet();
         CACHE_EPOCH.incrementAndGet();
         try {
            cancelActiveLoads.run();
            if (Files.isDirectory(root)) {
               try (var paths = Files.walk(root)) {
                  for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                     try { Files.deleteIfExists(path); } catch (IOException ignored) {}
                  }
               } catch (IOException error) {
                  TellusMinimap.LOGGER.debug("Failed to clear minimap disk cache {}", root, error);
               }
            }
         } finally {
            // A second epoch invalidates downloads that started while clearing was in progress.
            CACHE_EPOCH.incrementAndGet();
            CLEARING.decrementAndGet();
         }
      }
      return scan(root);
   }

   private record DiskEntry(Path path, long modifiedMillis, long size) {}

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }
}
