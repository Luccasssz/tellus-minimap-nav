package com.yucareux.tellusminimap.platform.neoforge1211.road;

import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import com.yucareux.tellusminimap.common.road.RoadTile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Clip before sampling; bridge/tunnel stations must still be measured on the original feature. */
final class RoadGeometry {
    record Column(int terrain, int surface, boolean water) {}
    record Position(double x, double z) {}
    record Feature(long wayId, String highway, boolean bridge, boolean tunnel, int level,
                   int clearanceMeters, double width, int lanes, List<Position> vertices) {}
    @FunctionalInterface
    interface Terrain {
        Column at(int x, int z) throws ReflectiveOperationException;
    }

    // Same JVM properties and bounds as the Tellus 0.8.4 full-chunk generator.
    private static final int BRIDGE_LEVEL_HEIGHT = TellusRoadSource.intProperty("tellus.osm.roads.bridgeLevelHeight", 3, 16);
    private static final int BRIDGE_MAX_RISE = TellusRoadSource.intProperty("tellus.osm.roads.bridgeMaxRise", 10, 64);
    private static final int BRIDGE_RAMP = TellusRoadSource.intProperty("tellus.osm.roads.bridgeRampHorizontalPerVertical", 4, 32);
    private int pointCount;
    private final int tileX, tileZ, minX, minZ, maxX, maxZ, minY, maxY;
    private final double scale;
    private final Terrain terrain;

    RoadGeometry(int tileX, int tileZ, int minY, int maxY, double scale, Terrain terrain) {
        this.tileX = tileX;
        this.tileZ = tileZ;
        minX = Math.multiplyExact(tileX, RoadTile.SIZE);
        minZ = Math.multiplyExact(tileZ, RoadTile.SIZE);
        maxX = Math.addExact(minX, RoadTile.SIZE);
        maxZ = Math.addExact(minZ, RoadTile.SIZE);
        this.minY = minY;
        this.maxY = maxY;
        this.scale = scale;
        this.terrain = terrain;
    }

    void append(Feature feature, Map<String, Road> roads) throws ReflectiveOperationException, InterruptedException {
        List<Position> path = feature.vertices;
        if (path.size() < 2) return;
        double[] stations = new double[path.size()];
        for (int i = 1; i < path.size(); i++) {
            Position a = path.get(i - 1);
            Position b = path.get(i);
            stations[i] = stations[i - 1] + Math.hypot(b.x - a.x, b.z - a.z);
        }
        double length = stations[path.size() - 1];
        if (!Double.isFinite(length) || length < 1e-6) return;

        int startY = 0, endY = 0;
        boolean sampledEnds = false;
        List<RoadPoint> piece = new ArrayList<>();
        for (int i = 1; i < path.size(); i++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            Position a = path.get(i - 1);
            Position b = path.get(i);
            double segment = stations[i] - stations[i - 1];
            if (segment < 1e-8) continue;
            double[] interval = clip(a, b);
            if (interval == null) {
                finish(feature, piece, roads);
                continue;
            }
            if (!sampledEnds && (feature.bridge || feature.tunnel)) {
                startY = column(path.get(0)).surface;
                endY = column(path.get(path.size() - 1)).surface;
                sampledEnds = true;
            }
            double enter = interval[0], leave = interval[1];
            double spacing = feature.bridge || feature.tunnel ? 4.0 : 12.0;
            int steps = Math.max(1, (int)Math.ceil(segment * (leave - enter) / spacing));
            for (int step = piece.isEmpty() ? 0 : 1; step <= steps; step++) {
                double fraction = mix(enter, leave, (double)step / steps);
                // Rounding below 1/4096 block makes a seam sampled from either side identical,
                // including its floor coordinate for terrain lookup.
                Position p = new Position(rounded(mix(a.x, b.x, fraction)), rounded(mix(a.z, b.z, fraction)));
                double station = stations[i - 1] + fraction * segment;
                int deck = deck(feature, station, length, startY, endY, column(p));
                RoadPoint point = new RoadPoint(p.x, Math.max(minY, Math.min(maxY, deck)) + 1.0, p.z);
                if (!piece.isEmpty() && piece.get(piece.size() - 1).equals(point)) continue;
                if (piece.size() == RoadTile.MAX_ROAD_POINTS) {
                    RoadPoint shared = piece.get(piece.size() - 1);
                    finish(feature, piece, roads);
                    piece.add(shared);
                }
                piece.add(point);
            }
            if (leave < 1.0) finish(feature, piece, roads);
        }
        finish(feature, piece, roads);
    }

    private Column column(Position p) throws ReflectiveOperationException {
        return terrain.at((int)Math.floor(rounded(p.x)), (int)Math.floor(rounded(p.z)));
    }

    private static double mix(double a, double b, double t) {
        return t == 1.0 ? b : a + (b - a) * t;
    }

    private static double rounded(double value) {
        return Math.rint(value * 4096.0) / 4096.0;
    }

    /** Slab intersection. Geometry on the eastern/southern edge belongs to the next tile. */
    private double[] clip(Position a, Position b) {
        if ((a.x == maxX && b.x == maxX) || (a.z == maxZ && b.z == maxZ)) return null;
        double[] range = {0, 1};
        if (!intersectAxis(a.x, b.x - a.x, minX, maxX, range)
                || !intersectAxis(a.z, b.z - a.z, minZ, maxZ, range)) return null;
        return range;
    }

    private static boolean intersectAxis(double start, double delta, int min, int max, double[] range) {
        if (delta == 0.0) return start >= min && start <= max;
        double first = (min - start) / delta, last = (max - start) / delta;
        range[0] = Math.max(range[0], Math.min(first, last));
        range[1] = Math.min(range[1], Math.max(first, last));
        return range[1] > range[0];
    }

    private int deck(Feature road, double station, double length, int start, int end, Column local) {
        if (!road.bridge && !road.tunnel) return local.surface;
        int baseline = (int)Math.round(mix(start, end, station / length));
        if (road.tunnel) {
            int requested = Math.min(baseline, local.surface);
            return local.terrain > requested + 1 ? requested : local.surface;
        }
        // Tellus 0.8.4 full-chunk bridge profile, including the water and valley clearance ramp.
        double edge = Math.min(station, length - station);
        int byLevel = Math.min(Math.max(road.level, 0) * BRIDGE_LEVEL_HEIGHT, BRIDGE_MAX_RISE);
        int targetRise = Math.min(byLevel, (int)(length / (2 * BRIDGE_RAMP)));
        int rise = (int)Math.round(Math.min(targetRise, edge / BRIDGE_RAMP));
        int targetClearance = Math.max(1, (int)Math.ceil(road.clearanceMeters / scale));
        double ramp = Math.min(length / 2.0, (double)targetClearance * BRIDGE_RAMP);
        int clearance = (int)Math.round(targetClearance * Math.min(1, edge / ramp));
        boolean valley = local.water || local.surface + Math.max(2, Math.round(4.0 / scale)) < baseline;
        return Math.max(baseline + rise, local.surface + (valley ? clearance : 0));
    }

    private static long hashPoint(long hash, RoadPoint point) {
        hash = (hash ^ Math.round(point.x() * 4096)) * 0x100000001b3L;
        return (hash ^ Math.round(point.z() * 4096)) * 0x100000001b3L;
    }

    private void finish(Feature feature, List<RoadPoint> points, Map<String, Road> roads) {
        if (points.size() >= 2) {
            long forward = 0xcbf29ce484222325L, reverse = forward;
            for (int i = 0; i < points.size(); i++) {
                forward = hashPoint(forward, points.get(i));
                reverse = hashPoint(reverse, points.get(points.size() - 1 - i));
            }
            long hash = Long.compareUnsigned(forward, reverse) <= 0 ? forward : reverse;
            String mode = feature.bridge ? "b" : feature.tunnel ? "t" : "n";
            String id = tileX + "/" + tileZ + "/" + feature.wayId + "/" + mode + feature.level + "/" + Long.toUnsignedString(hash, 36);
            if (!roads.containsKey(id)) {
                pointCount += points.size();
                if (pointCount > RoadTile.MAX_TILE_POINTS || roads.size() >= RoadTile.MAX_TILE_ROADS) {
                    throw new IllegalStateException("Tellus road tile exceeds the supported geometry budget");
                }
                roads.put(id, new Road(id, feature.wayId, feature.highway, feature.bridge, feature.tunnel,
                    feature.width, feature.lanes, points));
            }
        }
        points.clear();
    }
}
