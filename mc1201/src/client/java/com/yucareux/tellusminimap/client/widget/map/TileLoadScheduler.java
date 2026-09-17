package com.yucareux.tellusminimap.client.widget.map;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Per-backend tile load scheduling state backed by one process-wide bounded-priority worker pool.
 * Viewport priority, queued-task reprioritization and obsolete-request cancellation live here so
 * the tile cache runtime does not also have to own executor mechanics.
 */
final class TileLoadScheduler {
   private static final ThreadPoolExecutor MAP_IO = createGlobalExecutor();

   private final int minZoom;
   private final ConcurrentHashMap<SlippyMapTilePos, Integer> viewportPriorities = new ConcurrentHashMap<>();
   private final AtomicLong viewportEpoch = new AtomicLong();
   private final ConcurrentHashMap<SlippyMapTilePos, Future<?>> loadingTasks = new ConcurrentHashMap<>();

   TileLoadScheduler(int minZoom) {
      this.minZoom = minZoom;
   }

   void updateViewport(List<SlippyMapTilePos> visibleTiles, Consumer<SlippyMapTilePos> cancelActiveLoad) {
      this.updateViewports(visibleTiles == null ? List.of() : List.of(visibleTiles), cancelActiveLoad);
   }

   void updateViewports(Collection<List<SlippyMapTilePos>> viewports, Consumer<SlippyMapTilePos> cancelActiveLoad) {
      ConcurrentHashMap<SlippyMapTilePos, Integer> next = new ConcurrentHashMap<>();
      if (viewports != null) {
         for (List<SlippyMapTilePos> visibleTiles : viewports) {
            if (visibleTiles == null || visibleTiles.isEmpty()) continue;
            double centerX = visibleTiles.stream().mapToInt(SlippyMapTilePos::getX).average().orElse(0.0);
            double centerY = visibleTiles.stream().mapToInt(SlippyMapTilePos::getY).average().orElse(0.0);
            for (SlippyMapTilePos visible : visibleTiles) {
               int renderX = visible.getX();
               int renderY = visible.getY();
               int zoom = visible.getZoom();
               int worldSize = 1 << zoom;
               if (renderY < 0 || renderY >= worldSize) continue;
               int distance = (int)Math.round(Math.abs(renderX - centerX) + Math.abs(renderY - centerY));
               int level = 0;
               while (zoom >= this.minZoom) {
                  int size = 1 << zoom;
                  SlippyMapTilePos canonical = new SlippyMapTilePos(Math.floorMod(renderX, size), renderY, zoom);
                  int priority = level * 10_000 + distance;
                  next.merge(canonical, priority, Math::min);
                  if (zoom == this.minZoom) break;
                  renderX >>= 1;
                  renderY >>= 1;
                  zoom--;
                  level++;
               }
            }
         }
      }

      if (next.isEmpty()) {
         this.viewportPriorities.clear();
         this.viewportEpoch.incrementAndGet();
         for (var entry : this.loadingTasks.entrySet()) {
            Future<?> task = entry.getValue();
            if (task instanceof Runnable runnable) MAP_IO.remove(runnable);
            task.cancel(true);
            if (cancelActiveLoad != null) cancelActiveLoad.accept(entry.getKey());
            this.loadingTasks.remove(entry.getKey(), task);
         }
         MAP_IO.purge();
         return;
      }

      this.viewportPriorities.clear();
      this.viewportPriorities.putAll(next);
      long nextEpoch = this.viewportEpoch.incrementAndGet();

      for (var entry : this.loadingTasks.entrySet()) {
         Integer nextPriority = next.get(entry.getKey());
         Future<?> task = entry.getValue();
         if (nextPriority != null) {
            // PriorityBlockingQueue does not reorder an element when its priority fields change.
            // Remove -> mutate -> reinsert only if the task is still queued; a running task wins
            // the race and is left untouched.
            if (task instanceof TileLoadTask tileTask && MAP_IO.remove(tileTask)) {
               tileTask.reprioritize(nextPriority, nextEpoch);
               try { MAP_IO.execute(tileTask); }
               catch (RejectedExecutionException rejected) {
                  this.loadingTasks.remove(entry.getKey(), tileTask);
                  tileTask.cancel(false);
               }
            }
            continue;
         }
         if (task instanceof Runnable runnable) MAP_IO.remove(runnable);
         task.cancel(true);
         if (cancelActiveLoad != null) cancelActiveLoad.accept(entry.getKey());
         this.loadingTasks.remove(entry.getKey(), task);
      }
      MAP_IO.purge();
   }

   boolean isVisible(SlippyMapTilePos pos) {
      return this.viewportPriorities.containsKey(pos);
   }

   boolean submit(SlippyMapTilePos pos, Callable<Void> load) {
      TileLoadTask task = new TileLoadTask(
         pos, this.requestPriority(pos), this.viewportEpoch.get(), load,
         () -> TileLoadScheduler.this.loadingTasks.remove(pos)
      );
      Future<?> existing = this.loadingTasks.putIfAbsent(pos, task);
      if (existing != null) return false;
      try {
         int queueLimit = intProperty("tellusminimap.map.downloadQueue", 160, 16, 2048);
         if (MAP_IO.getQueue().size() >= queueLimit) {
            Runnable worst = MAP_IO.getQueue().stream().max(TileLoadScheduler::compareQueued).orElse(null);
            if (worst instanceof TileLoadTask worstTask && task.compareTo(worstTask) < 0) {
               MAP_IO.remove(worst);
               worstTask.cancel(false);
            } else {
               throw new RejectedExecutionException("lower-priority tile request");
            }
         }
         MAP_IO.execute(task);
         return true;
      } catch (RejectedExecutionException rejected) {
         this.loadingTasks.remove(pos, task);
         task.cancel(false);
         // A bounded queue intentionally drops obsolete off-screen requests. A later frame can
         // request the tile again when capacity is available.
         return false;
      }
   }

   void cancel(SlippyMapTilePos pos) {
      Future<?> task = this.loadingTasks.remove(pos);
      if (task != null) task.cancel(true);
   }

   void cancelAll() {
      for (Future<?> task : this.loadingTasks.values()) task.cancel(true);
      this.loadingTasks.clear();
      MAP_IO.purge();
   }

   int loadingCount() {
      return this.loadingTasks.size();
   }

   private int requestPriority(SlippyMapTilePos pos) {
      return this.viewportPriorities.getOrDefault(pos, 1_000_000);
   }

   private static ThreadPoolExecutor createGlobalExecutor() {
      int threads = intProperty("tellusminimap.map.downloadThreads", 3, 1, 8);
      ThreadPoolExecutor executor = new ThreadPoolExecutor(
         threads, threads, 0L, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<>(),
         new ThreadFactoryBuilder().setDaemon(true).setNameFormat("tellus-minimap-map-io-%d").build(),
         new ThreadPoolExecutor.AbortPolicy()
      );
      executor.prestartAllCoreThreads();
      return executor;
   }

   private static int compareQueued(Runnable a, Runnable b) {
      if (a instanceof TileLoadTask ta && b instanceof TileLoadTask tb) return ta.compareTo(tb);
      if (a instanceof TileLoadTask) return -1;
      if (b instanceof TileLoadTask) return 1;
      return 0;
   }

   private static final class TileLoadTask extends FutureTask<Void> implements Comparable<TileLoadTask> {
      private static final AtomicLong SEQUENCE = new AtomicLong();
      private final SlippyMapTilePos pos;
      private volatile int priority;
      private volatile long viewportEpoch;
      private final long sequence = SEQUENCE.getAndIncrement();
      private final Runnable onDone;

      private TileLoadTask(SlippyMapTilePos pos, int priority, long viewportEpoch, Callable<Void> callable, Runnable onDone) {
         super(callable);
         this.pos = pos;
         this.priority = priority;
         this.viewportEpoch = viewportEpoch;
         this.onDone = onDone;
      }

      private void reprioritize(int priority, long viewportEpoch) {
         this.priority = priority;
         this.viewportEpoch = viewportEpoch;
      }

      @Override public int compareTo(TileLoadTask other) {
         int byPriority = Integer.compare(this.priority, other.priority);
         if (byPriority != 0) return byPriority;
         int byEpoch = Long.compare(other.viewportEpoch, this.viewportEpoch);
         return byEpoch != 0 ? byEpoch : Long.compare(this.sequence, other.sequence);
      }

      @Override protected void done() {
         if (this.onDone != null) this.onDone.run();
      }
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }
}
