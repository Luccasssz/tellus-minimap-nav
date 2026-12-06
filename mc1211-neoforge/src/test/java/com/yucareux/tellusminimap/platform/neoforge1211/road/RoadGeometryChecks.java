package com.yucareux.tellusminimap.platform.neoforge1211.road;

import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import com.yucareux.tellusminimap.common.road.RoadTile;
import com.yucareux.tellusminimap.common.road.RoadTileCache;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class RoadGeometryChecks {
    private static final RoadGeometry.Terrain FLAT = (x, z) -> new RoadGeometry.Column(70, 70, false);

    public static void main(String[] args) throws Exception {
        crossingAndReentry();
        bridgeAndTunnel();
        longRoadPieces();
        check(TellusRoadSource.maxDhDetail(4, 12, 128) == 5, "DH cell threshold inclusive");
        check(TellusRoadSource.maxDhDetail(4, 3, 128) == 3, "DH configured limit");
        check(TellusRoadSource.maxDhDetail(4, 12, 2) == -1, "no DH road-bearing detail");
        cacheLifecycle();
        System.out.println("Road geometry and cache checks passed");
    }

    private static void crossingAndReentry() throws Exception {
        RoadGeometry.Feature through = feature(false, false, -100, 1, 700, 101);
        Road left = extract(-1, through, FLAT).get(0);
        Road center = extract(0, through, FLAT).get(0);
        Road right = extract(1, through, FLAT).get(0);
        check(last(left).equals(first(center)) && last(center).equals(first(right)), "shared seams");
        check(first(center).x() == 0 && last(center).x() == 512, "tile bounds");
        for (int i = 1; i < center.points().size(); i++) {
            RoadPoint a = center.points().get(i - 1), b = center.points().get(i);
            check(Math.hypot(b.x() - a.x(), b.z() - a.z()) <= 12.001 && b.y() == 71, "sampling distance");
        }
        RoadGeometry.Feature loop = feature(false, false, 510, 40, 550, 40, 560, 80, 490, 80);
        check(extract(0, loop, FLAT).size() == 2, "outside part must not connect separate pieces");
        RoadGeometry.Feature boundary = feature(false, false, 512, 1, 512, 130);
        check(extract(0, boundary, FLAT).isEmpty() && extract(1, boundary, FLAT).size() == 1, "edge ownership");
        check(extract(0, feature(false, false, -5, 5, 5, -5), FLAT).isEmpty(), "touching one corner");
        check(RoadTile.index(-0.1) == -1 && RoadTile.index(-512) == -1 && RoadTile.index(-512.1) == -2, "negative tiles");
        RoadGeometry geometry = new RoadGeometry(0, 0, -64, 320, 1.0, FLAT);
        Map<String, Road> roads = new LinkedHashMap<>();
        geometry.append(through, roads);
        geometry.append(through, roads);
        geometry.append(feature(false, false, 700, 101, -100, 1), roads);
        check(roads.size() == 1 && roads.containsKey(center.id()), "deterministic duplicate filtering");
    }

    private static void bridgeAndTunnel() throws Exception {
        RoadGeometry.Feature bridge = feature(true, false, 480, 10, 544, 10);
        RoadGeometry.Terrain river = (x, z) -> x == 480 || x == 544 ? FLAT.at(x, z) : new RoadGeometry.Column(62, 70, true);
        Road west = extract(0, bridge, river).get(0);
        Road east = extract(1, bridge, river).get(0);
        check(west.bridge() && first(west).y() == 71 && last(east).y() == 71, "bridge landings");
        check(last(west).equals(first(east)) && last(west).y() == 77, "river clearance at seam");
        RoadGeometry.Terrain hill = (x, z) -> x > 0 && x < 32 ? new RoadGeometry.Column(95, 95, false) : FLAT.at(x, z);
        Road tunnel = extract(0, feature(false, true, 0, 30, 32, 30), hill).get(0);
        check(tunnel.tunnel() && tunnel.points().stream().allMatch(p -> p.y() == 71), "tunnel deck below hill");
        Road surface = extract(0, feature(false, false, 0, 30, 32, 30), hill).get(0);
        check(surface.points().stream().anyMatch(p -> p.y() == 96), "surface street follows hill");
    }

    private static void longRoadPieces() throws Exception {
        List<RoadGeometry.Position> path = new ArrayList<>();
        for (int i = 0; i < 9000; i++) path.add(new RoadGeometry.Position(10 + i * 0.01, 10));
        RoadGeometry.Feature longRoad = new RoadGeometry.Feature(5, "service", false, false, 0, 5, 3, 1, path);
        List<Road> roads = extract(0, longRoad, FLAT);
        check(roads.size() == 2 && roads.get(0).points().size() == RoadTile.MAX_ROAD_POINTS, "wire budget");
        check(last(roads.get(0)).equals(first(roads.get(1))), "split road remains connected");
        check(roads.get(1).points().size() == 9000 - RoadTile.MAX_ROAD_POINTS + 1, "all vertices retained");
    }

    private static void cacheLifecycle() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        try (RoadTileCache cache = new RoadTileCache((x, z) -> {
            loads.incrementAndGet();
            release.await(3, TimeUnit.SECONDS);
            return new RoadTile(x, z, List.of());
        })) {
            CompletableFuture<RoadTile> first = cache.request(7, -4);
            CompletableFuture<RoadTile> second = cache.request(7, -4);
            first.cancel(false);
            release.countDown();
            RoadTile tile = second.get(3, TimeUnit.SECONDS);
            check(cache.request(7, -4).join() == tile && loads.get() == 1, "coalescing and subscriber cancellation");
        }

        CountDownLatch holding = new CountDownLatch(1);
        RoadTileCache closed = new RoadTileCache((x, z) -> {
            holding.await(3, TimeUnit.SECONDS);
            return new RoadTile(x, z, List.of());
        });
        CompletableFuture<RoadTile> pending = closed.request(1, 2);
        closed.close();
        check(pending.isCompletedExceptionally() && closed.request(1, 2).isCompletedExceptionally(), "world unload");

        AtomicInteger retries = new AtomicInteger();
        try (RoadTileCache cache = new RoadTileCache((x, z) -> {
            if (retries.getAndIncrement() == 0) throw new IOException("cold tile");
            return new RoadTile(x, z, List.of());
        })) {
            check(cache.request(0, 0).handle((t, e) -> e != null).get(3, TimeUnit.SECONDS), "failed tile");
            check(cache.request(0, 0).isCompletedExceptionally() && retries.get() == 1, "retry backoff");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            while (cache.request(0, 0).handle((t, e) -> e != null).get(3, TimeUnit.SECONDS)) {
                check(System.nanoTime() < deadline, "retry deadline");
                Thread.sleep(50);
            }
            check(retries.get() == 2, "cold tile recovery");
        }
    }

    private static RoadGeometry.Feature feature(boolean bridge, boolean tunnel, double... coordinates) {
        List<RoadGeometry.Position> points = new ArrayList<>();
        for (int i = 0; i < coordinates.length; i += 2) {
            points.add(new RoadGeometry.Position(coordinates[i], coordinates[i + 1]));
        }
        return new RoadGeometry.Feature(42, "primary", bridge, tunnel, 1, 6, 7, 2, points);
    }

    private static List<Road> extract(int tileX, RoadGeometry.Feature feature, RoadGeometry.Terrain terrain) throws Exception {
        RoadGeometry geometry = new RoadGeometry(tileX, 0, -64, 319, 1.0, terrain);
        Map<String, Road> roads = new LinkedHashMap<>();
        geometry.append(feature, roads);
        return List.copyOf(roads.values());
    }

    private static RoadPoint first(Road road) { return road.points().get(0); }
    private static RoadPoint last(Road road) { return road.points().get(road.points().size() - 1); }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
