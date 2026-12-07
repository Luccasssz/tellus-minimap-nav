package com.yucareux.tellusminimap.platform.neoforge1211.traffic;

import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import com.yucareux.tellusminimap.common.road.RoadTile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Stateless motion by distance along the clipped world-space centerline. */
final class TrafficRoads {
    // Server transport accepts at most 64 tiles from the player on each axis.
    static final int MAX_DISTANCE = Math.clamp(Integer.getInteger("tellusMinimap.trafficRange", 32768), 512, 32768);
    private static final int[] TILE_BUDGET = {9, 16, 16, 12};
    static final int[] POSE_BUDGET = {384, 512, 768};
    static int tileBudget(int tier, int range) {
        if (tier == 0) return 9;
        double outer = Math.min(range, tier == 1 ? 1536 : tier == 2 ? 4096 : MAX_DISTANCE);
        double inner = tier == 1 ? 0 : tier == 2 ? 1536 : 4096;
        double area = Math.PI * Math.max(0, outer * outer - inner * inner) / (RoadTile.SIZE * (double)RoadTile.SIZE);
        // Increase spatial coverage with radius, but bound memory and network work.
        return Math.min(tier == 1 ? 32 : tier == 2 ? 112 : 384, Math.max(TILE_BUDGET[tier], (int)Math.ceil(area * .25)));
    }
    static final int[] UPDATE_TICKS = {1, 3, 6};
    record Profile(double speed, double perKm) {}
    record Pose(double x, double y, double z, double fx, double fz, double slope, long seed, int maxDetail, boolean mainRoad) {}
    record Tile(int x, int z, int tier, int slice, double priority) {}
    private static final Profile HIGHWAY = new Profile(25, 12), ARTERIAL = new Profile(16, 14),
        STREET = new Profile(9, 8), SERVICE = new Profile(6, 4);

    static Profile profile(Road road) {
        if (road.tunnel()) return null;
        return switch (road.highway()) {
            case "motorway", "motorway_link", "trunk", "trunk_link" -> HIGHWAY;
            case "primary", "primary_link", "secondary", "secondary_link", "tertiary", "tertiary_link" -> ARTERIAL;
            case "unclassified", "residential", "road" -> STREET;
            case "living_street", "service" -> SERVICE;
            default -> null;
        };
    }

    static boolean distantRange(double distance, double min, double max) {
        return distance > min && distance <= max;
    }

    static int tier(double distance) {
        return distance < 1536 ? 0 : distance < 4096 ? 1 : 2;
    }

    static List<Tile> selectTiles(double cx, double cz, double yaw, int range) {
        int size = RoadTile.SIZE, originX = RoadTile.index(cx), originZ = RoadTile.index(cz);
        int steps = Math.max(1, (range + size - 1) / size);
        double lookX = -Math.sin(Math.toRadians(yaw)), lookZ = Math.cos(Math.toRadians(yaw));
        var candidates = new ArrayList<Tile>();
        for (int dz = -steps; dz <= steps; dz++) {
            for (int dx = -steps; dx <= steps; dx++) {
                int x = originX + dx, z = originZ + dz;
                double ox = (x + .5) * size - cx, oz = (z + .5) * size - cz;
                double dist = Math.hypot(ox, oz);
                boolean near = Math.max(Math.abs(dx), Math.abs(dz)) <= 1;
                if (!near && (dist > range + size * .71 || !DhCoverage.overlapsTile(x, z))) continue;
                int tier = near ? 0 : 1 + tier(dist);
                double alignment = (lookX * ox + lookZ * oz) / Math.max(1, dist);
                // A separate quota lets the outer bands appear even in a dense inner ring.
                // A stable spatial hash spreads requests across directions. Camera rotation
                // must not discard and recreate the entire distant road selection.
                double priority = near ? dist : unit(mix(((long)x << 32) ^ (z & 0xffffffffL)));
                candidates.add(new Tile(x, z, tier, radialSlice(tier, dist, range), priority));
            }
        }
        candidates.sort(Comparator.comparingInt(Tile::tier).thenComparingDouble(Tile::priority));
        return distribute(candidates, range);
    }

    static int radialSlice(int tier, double distance, int range) {
        if (tier == 0) return 0;
        double start = tier == 1 ? 0 : tier == 2 ? 1536 : 4096;
        double end = Math.min(range, tier == 1 ? 1536 : tier == 2 ? 4096 : MAX_DISTANCE);
        if (tier == 2 && end > 3500) {
            return distance > 3500 ? 3 : Math.clamp((int)((distance - start) * 3 / (3500 - start)), 0, 2);
        }
        return Math.clamp((int)((distance - start) * 4 / Math.max(1, end - start)), 0, 3);
    }

    /** Keep a few tiles from every populated distance slice; sparse slices donate their unused slots. */
    static List<Tile> distribute(List<Tile> candidates) { return distribute(candidates, 0); }

    static List<Tile> distribute(List<Tile> candidates, int range) {
        var result = new ArrayList<Tile>();
        int[] used = new int[4];
        int[][] slices = new int[4][4];
        for (Tile tile : candidates) {
            int tier = tile.tier();
            int allowance = tier == 0 ? tileBudget(tier, range) : tileBudget(tier, range) / 4;
            if (slices[tier][tile.slice()] < allowance) {
                slices[tier][tile.slice()]++;
                used[tier]++;
                result.add(tile);
            }
        }
        for (Tile tile : candidates) {
            if (used[tile.tier()] < tileBudget(tile.tier(), range) && !result.contains(tile)) {
                used[tile.tier()]++;
                result.add(tile);
            }
        }
        return result;
    }

    /** Reserve space for every distance slice, with a single bounded overflow shared by sparse slices. */
    static final class PoseBudget {
        final int capacity;
        final int[] counts = new int[4];
        final ArrayList<Pose> reserved;
        final ArrayList<Pose> overflow;

        PoseBudget(int capacity) {
            this.capacity = capacity;
            reserved = new ArrayList<>(capacity);
            overflow = new ArrayList<>(capacity);
        }

        void reset() {
            Arrays.fill(counts, 0);
            reserved.clear();
            overflow.clear();
        }

        boolean wants(int slice) { return counts[slice] < capacity / 4 || overflow.size() < capacity; }

        boolean add(int slice, Pose pose) {
            if (counts[slice] < capacity / 4) {
                reserved.add(pose);
                counts[slice]++;
            } else if (overflow.size() < capacity) {
                overflow.add(pose);
            }
            return reserved.size() == capacity;
        }

        void finish(List<Pose> output) {
            output.addAll(reserved);
            for (int i = 0; i < overflow.size() && output.size() < capacity; i++) output.add(overflow.get(i));
        }
    }

    static final class Path {
        final Road road;
        final Profile profile;
        final double[] lengths;
        final double length;
        final int count, maxDetail;
        final long seed;
        final double centerX, centerZ;

        Path(Road road, int maxDetail) {
            this.maxDetail = maxDetail;
            this.road = road;
            profile = profile(road);
            var points = road.points();
            lengths = new double[points.size()];
            for (int i = 1; i < lengths.length; i++) {
                var a = points.get(i - 1);
                var b = points.get(i);
                lengths[i] = lengths[i - 1] + Math.hypot(a.x() - b.x(), a.z() - b.z());
            }
            length = lengths[lengths.length - 1];
            centerX = (points.getFirst().x() + points.getLast().x()) * .5;
            centerZ = (points.getFirst().z() + points.getLast().z()) * .5;
            seed = mix(road.id().hashCode() ^ road.wayId());
            double expected = profile.perKm() * length / 1000.0;
            count = length < 8 ? 0 : Math.min(24, (int)(expected + unit(seed)));
        }

        Pose sample(int index, double seconds, boolean leftHand) {
            long id = mix(seed + index);
            boolean reverse = (id & 1) != 0;
            double speed = profile.speed() * (.82 + .18 * unit(id));
            double phase = (index + unit(mix(id))) * length / count;
            double offset = (seconds * speed + phase) % length;
            double at = reverse ? length - offset : offset;
            int hit = Arrays.binarySearch(lengths, at);
            int i = Math.clamp(hit >= 0 ? hit + 1 : -hit - 1, 1, lengths.length - 1);
            while (i < lengths.length - 1 && lengths[i] <= lengths[i - 1]) i++;
            double segment = lengths[i] - lengths[i - 1];
            if (segment < .001) return null;
            RoadPoint a = road.points().get(i - 1), b = road.points().get(i);
            double t = Math.clamp((at - lengths[i - 1]) / segment, 0, 1);
            double direction = reverse ? -1 : 1;
            double fx = direction * (b.x() - a.x()) / segment, fz = direction * (b.z() - a.z()) / segment;
            double lane = Math.min(2, road.width() * .24) * (leftHand ? -1 : 1);
            // In Minecraft, +Z is south. Right of +Z is -X.
            return new Pose(a.x() + t * (b.x() - a.x()) - fz * lane, a.y() + t * (b.y() - a.y()),
                a.z() + t * (b.z() - a.z()) + fx * lane, fx, fz, direction * (b.y() - a.y()) / segment, id, maxDetail, profile == HIGHWAY || profile == ARTERIAL);
        }
    }

    static long mix(long value) {
        value ^= value >>> 33;
        value *= 0xff51afd7ed558ccdL;
        value ^= value >>> 33;
        value *= 0xc4ceb9fe1a85ec53L;
        return value ^ (value >>> 33);
    }

    static double unit(long seed) { return (seed >>> 11) * 0x1.0p-53; }
}
