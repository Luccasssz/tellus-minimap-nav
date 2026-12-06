package com.yucareux.tellusminimap.common.road;

/** World-space centerline at the top face of the road. */
public record RoadPoint(double x, double y, double z) {
    public RoadPoint {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Non-finite road point");
        }
    }
}
