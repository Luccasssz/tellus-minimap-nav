package com.yucareux.tellusminimap.common.road;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Client-thread cache. A platform starts each tick with the actual world identity and negotiated transport. */
public final class ClientRoadTiles {
    @FunctionalInterface
    public interface Sender { void request(long token, int x, int z); }
    private record Key(int x, int z) {}
    private record Cached(RoadTile tile, int points, long expires) {}
    private static final class Pending {
        final long token;
        long lastActivity;
        final List<Road> roads = new ArrayList<>();
        int points, next, count, maxDhRoadDetail;
        Pending(long token, long tick) { this.token = token; lastActivity = tick; }
    }

    public static final int MAX_DISTANCE_TILES = 64;
    private static final int MAX_TILES = 1024, MAX_POINTS = 1_024_000;
    private static final Map<Key, Cached> tiles = new LinkedHashMap<>(64, 0.75f, true);
    private static final Map<Key, Pending> pending = new HashMap<>();
    private static final Map<Key, Long> retryAfter = new LinkedHashMap<>();
    private static Object world;
    private static Sender sender;
    private static long tick, nextToken, revision, priorityDemand;
    private static int centerX, centerZ, budget, cachedPoints;
    private static List<RoadTile> snapshot;

    private ClientRoadTiles() {}
    public static boolean available() { return sender != null; }
    public static long revision() { return revision; }

    public static List<RoadTile> snapshot() {
        if (snapshot == null) snapshot = tiles.values().stream().map(Cached::tile).toList();
        return snapshot;
    }

    public static void beginTick(Object level, Sender transport, int playerTileX, int playerTileZ) {
        if (level != world || (transport == null) != (sender == null)) clear();
        world = level;
        sender = transport;
        centerX = playerTileX;
        centerZ = playerTileZ;
        if (tick++ % 5 == 0) budget = 4;
        pending.values().removeIf(p -> tick - p.lastActivity >= 1200);
        retryAfter.values().removeIf(retry -> retry <= tick);
    }

    public static void clear() {
        tiles.clear();
        pending.clear();
        retryAfter.clear();
        cachedPoints = 0;
        tick = 0;
        priorityDemand = -100;
        sender = null;
        world = null;
        changed();
    }

    public static void request(int x, int z) { request(x, z, true); }
    public static void requestBackground(int x, int z) { request(x, z, false); }

    private static void request(int x, int z, boolean priority) {
        if (sender == null || Math.abs((long)x - centerX) > MAX_DISTANCE_TILES
                || Math.abs((long)z - centerZ) > MAX_DISTANCE_TILES) return;
        Key key = new Key(x, z);
        Cached cached = tiles.get(key);
        if (cached != null && tick < cached.expires) return;
        if (pending.containsKey(key) || retryAfter.containsKey(key)) return;
        if (priority) priorityDemand = tick;
        boolean reserve = !priority && tick - priorityDemand < 10;
        if (budget <= (reserve ? 1 : 0) || pending.size() >= (reserve ? 3 : 4)) return;
        Pending work = new Pending(++nextToken, tick);
        pending.put(key, work);
        budget--;
        sender.request(work.token, x, z);
    }

    /** A null page is a retryable miss. Reconnects, retries and out-of-order pages cannot publish stale roads. */
    public static void receive(long token, int x, int z, RoadTilePage page) {
        Key key = new Key(x, z);
        Pending work = pending.get(key);
        if (work == null || work.token != token) return;
        if (page == null || page.index() != work.next || (work.next != 0 && (page.count() != work.count || page.maxDhRoadDetail() != work.maxDhRoadDetail))
                || work.roads.size() + page.roads().size() > RoadTilePage.MAX_TILE_ROADS
                || work.points + RoadTilePage.points(page.roads()) > RoadTilePage.MAX_TILE_POINTS) {
            pending.remove(key);
            retryAfter.put(key, tick + 100);
            if (retryAfter.size() > MAX_TILES) retryAfter.remove(retryAfter.keySet().iterator().next());
            return;
        }
        work.lastActivity = tick;
        work.count = page.count();
        work.maxDhRoadDetail = page.maxDhRoadDetail();
        work.points += RoadTilePage.points(page.roads());
        work.roads.addAll(page.roads());
        if (++work.next < work.count) return;
        pending.remove(key);
        RoadTile tile = new RoadTile(x, z, work.roads, work.maxDhRoadDetail);
        Cached previous = tiles.put(key, new Cached(tile, work.points, tick + (work.roads.isEmpty() ? 1200 : 36_000)));
        cachedPoints += work.points - (previous == null ? 0 : previous.points);
        while (tiles.size() > MAX_TILES || cachedPoints > MAX_POINTS) {
            var oldest = tiles.values().iterator();
            cachedPoints -= oldest.next().points;
            oldest.remove();
        }
        changed();
    }

    private static void changed() { revision++; snapshot = null; }
}
