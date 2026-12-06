package com.yucareux.tellusminimap.common.road;

import java.util.List;

public record RoadTile(int tileX, int tileZ, List<Road> roads, int maxDhRoadDetail) {
    public static final int SIZE = 512;

    public static final int MAX_ROAD_POINTS = 8_192;
    public static final int MAX_TILE_POINTS = 128_000;
    public static final int MAX_TILE_ROADS = 24_000;

    public RoadTile(int tileX, int tileZ, List<Road> roads) {
        this(tileX, tileZ, roads, -1);
    }

    public RoadTile {
        if (maxDhRoadDetail < -1 || maxDhRoadDetail > 24) throw new IllegalArgumentException("Invalid DH road detail");
        roads = List.copyOf(roads);
    }

    public static int index(double block) {
        return (int)Math.floor(block / SIZE);
    }
}
