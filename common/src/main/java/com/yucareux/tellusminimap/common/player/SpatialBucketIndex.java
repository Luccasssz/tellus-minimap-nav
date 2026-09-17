package com.yucareux.tellusminimap.common.player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/** Fixed-size X/Z spatial buckets for near-player radar queries. */
public final class SpatialBucketIndex<T> {
    private final double bucketSize;
    private final ToDoubleFunction<T> x;
    private final ToDoubleFunction<T> z;
    private final Map<Long, List<T>> buckets = new HashMap<>();

    public SpatialBucketIndex(double bucketSize, ToDoubleFunction<T> x, ToDoubleFunction<T> z) {
        if (!(bucketSize > 0.0) || !Double.isFinite(bucketSize)) throw new IllegalArgumentException("bucketSize");
        this.bucketSize = bucketSize;
        this.x = x;
        this.z = z;
    }

    public void add(T value) {
        if (value == null) return;
        int bx = bucket(this.x.applyAsDouble(value));
        int bz = bucket(this.z.applyAsDouble(value));
        this.buckets.computeIfAbsent(key(bx, bz), ignored -> new ArrayList<>()).add(value);
    }

    public List<T> within(double centerX, double centerZ, double radius) {
        return collectWithin(centerX, centerZ, radius);
    }

    /**
     * Returns at most {@code limit} points within {@code radius}, preferring the nearest points.
     * The common case (candidate count <= limit) avoids sorting entirely. When truncation is
     * required, Java's stable list sort preserves deterministic bucket/insertion order for equal
     * distances so a crowded radar does not churn markers merely because of the packet cap.
     */
    public List<T> withinNearest(double centerX, double centerZ, double radius, int limit) {
        if (limit <= 0) return List.of();
        List<T> candidates = collectWithin(centerX, centerZ, radius);
        if (candidates.size() <= limit) return candidates;

        ArrayList<T> nearest = new ArrayList<>(candidates);
        nearest.sort(Comparator.comparingDouble(value -> distanceSquared(value, centerX, centerZ)));
        return List.copyOf(nearest.subList(0, limit));
    }

    private List<T> collectWithin(double centerX, double centerZ, double radius) {
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ) || !(radius >= 0.0) || !Double.isFinite(radius)) return List.of();
        int minX = bucket(centerX - radius);
        int maxX = bucket(centerX + radius);
        int minZ = bucket(centerZ - radius);
        int maxZ = bucket(centerZ + radius);
        double radiusSq = radius * radius;
        ArrayList<T> out = new ArrayList<>();
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                List<T> values = this.buckets.get(key(bx, bz));
                if (values == null) continue;
                for (T value : values) {
                    if (distanceSquared(value, centerX, centerZ) <= radiusSq) out.add(value);
                }
            }
        }
        return List.copyOf(out);
    }

    private double distanceSquared(T value, double centerX, double centerZ) {
        double dx = this.x.applyAsDouble(value) - centerX;
        double dz = this.z.applyAsDouble(value) - centerZ;
        return dx * dx + dz * dz;
    }

    private int bucket(double coordinate) { return (int)Math.floor(coordinate / this.bucketSize); }
    private static long key(int x, int z) { return ((long)x << 32) ^ (z & 0xFFFFFFFFL); }
}
