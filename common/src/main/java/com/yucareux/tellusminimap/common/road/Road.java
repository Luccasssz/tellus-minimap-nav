package com.yucareux.tellusminimap.common.road;

import java.util.List;
import java.util.Objects;

/** One contiguous part of a Tellus road feature within a tile. Width is in blocks. */
public record Road(String id, long wayId, String highway, boolean bridge, boolean tunnel,
                   double width, int lanes, List<RoadPoint> points) {
    public Road {
        Objects.requireNonNull(id);
        Objects.requireNonNull(highway);
        points = List.copyOf(points);
        if (points.size() < 2 || !Double.isFinite(width) || width <= 0 || (bridge && tunnel)) {
            throw new IllegalArgumentException("Invalid road geometry");
        }
    }
}
