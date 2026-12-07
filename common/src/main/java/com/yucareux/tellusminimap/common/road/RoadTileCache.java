package com.yucareux.tellusminimap.common.road;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Per-world, bounded; never executes terrain or data-source work on the requester. */
public final class RoadTileCache implements AutoCloseable {
    @FunctionalInterface
    public interface Loader {
        RoadTile load(int tileX, int tileZ) throws Exception;
    }

    private record Key(int x, int z) {}
    private record Entry(CompletableFuture<RoadTile> result, long expires, int points) {}
    private static final int CACHE_SIZE = 128;
    private static final int CACHE_POINTS = 512_000;
    private int cachedPoints;
    private final Map<Key, CompletableFuture<RoadTile>> loading = new HashMap<>();
    private final Map<Key, Entry> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Loader loader;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32), task -> {
            Thread thread = new Thread(task, "Tellus Minimap road tile");
            thread.setDaemon(true);
            return thread;
        });
    private boolean closed;

    public RoadTileCache(Loader loader) {
        this.loader = Objects.requireNonNull(loader);
        workers.allowCoreThreadTimeOut(true);
    }

    public synchronized CompletableFuture<RoadTile> request(int tileX, int tileZ) {
        if (closed) return CompletableFuture.failedFuture(new CancellationException("World unloaded"));
        Key key = new Key(tileX, tileZ);
        Entry cached = cache.get(key);
        if (cached != null && System.nanoTime() - cached.expires < 0) return cached.result.copy();
        if (cached != null) {
            cache.remove(key);
            cachedPoints -= cached.points;
        }
        CompletableFuture<RoadTile> pending = loading.get(key);
        if (pending != null) return pending.copy();
        CompletableFuture<RoadTile> result = new CompletableFuture<>();
        loading.put(key, result);
        try {
            workers.execute(() -> load(key, result));
        } catch (RejectedExecutionException full) {
            loading.remove(key);
            result.completeExceptionally(full);
        }
        return result.copy();
    }

    private void load(Key key, CompletableFuture<RoadTile> result) {
        RoadTile tile = null;
        Throwable failure = null;
        try {
            tile = Objects.requireNonNull(loader.load(key.x, key.z));
            if (tile.tileX() != key.x || tile.tileZ() != key.z) {
                throw new IllegalArgumentException("Loader returned a different road tile");
            }
        } catch (Throwable error) {
            failure = error;
        }

        int points = tile == null ? 0 : tile.roads().stream().mapToInt(road -> road.points().size()).sum();
        synchronized (this) {
            if (!closed) {
                long ttlSeconds = failure != null ? 3 : (tile.roads().isEmpty() ? 60 : 1800);
                cache.put(key, new Entry(result, System.nanoTime() + TimeUnit.SECONDS.toNanos(ttlSeconds), points));
                cachedPoints += points;
                while (cache.size() > CACHE_SIZE || cachedPoints > CACHE_POINTS) {
                    Key oldest = cache.keySet().iterator().next();
                    cachedPoints -= cache.remove(oldest).points;
                }
            }
            loading.remove(key);
            if (closed) failure = new CancellationException("World unloaded");
        }
        if (failure == null) result.complete(tile);
        else result.completeExceptionally(failure);
        if (failure instanceof Error fatal) throw fatal;
    }

    @Override
    public void close() {
        ArrayList<CompletableFuture<RoadTile>> cancelled;
        synchronized (this) {
            closed = true;
            workers.shutdownNow();
            cancelled = new ArrayList<>(loading.values());
            loading.clear();
            cache.clear();
            cachedPoints = 0;
        }
        for (CompletableFuture<RoadTile> work : cancelled) work.cancel(false);
    }
}
