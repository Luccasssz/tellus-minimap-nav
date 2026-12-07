package com.yucareux.tellusminimap.common.road;

import java.util.ArrayList;
import java.util.List;

/** A tile is published atomically after its last page. Limits also apply to the network decoder. */
public record RoadTilePage(int index, int count, List<Road> roads, int maxDhRoadDetail) {
    public static final int MAX_PAGES = 64;
    public static final int MAX_PAGE_ROADS = 512;
    public static final int MAX_PAGE_POINTS = RoadTile.MAX_ROAD_POINTS;
    public static final int MAX_TILE_ROADS = RoadTile.MAX_TILE_ROADS;
    public static final int MAX_TILE_POINTS = RoadTile.MAX_TILE_POINTS;
    public static final int MAX_ID = 128;
    public static final int MAX_HIGHWAY = 64;

    public RoadTilePage {
        roads = List.copyOf(roads);
        if (maxDhRoadDetail < -1 || maxDhRoadDetail > 24 || count < 1 || count > MAX_PAGES || index < 0 || index >= count || roads.size() > MAX_PAGE_ROADS
                || points(roads) > MAX_PAGE_POINTS) throw new IllegalArgumentException("Invalid road tile page");
    }

    public static int points(List<Road> roads) {
        return roads.stream().mapToInt(road -> road.points().size()).sum();
    }

    public static List<RoadTilePage> split(RoadTile tile) {
        List<Road> roads = tile.roads();
        if (roads.size() > MAX_TILE_ROADS || points(roads) > MAX_TILE_POINTS) {
            throw new IllegalArgumentException("Road tile exceeds transfer limit");
        }
        List<List<Road>> parts = new ArrayList<>();
        int first = 0;
        int vertices = 0;
        for (int i = 0; i < roads.size(); i++) {
            Road road = roads.get(i);
            int size = road.points().size();
            if (size > MAX_PAGE_POINTS || road.id().length() > MAX_ID || road.highway().length() > MAX_HIGHWAY) {
                throw new IllegalArgumentException("Road exceeds transfer limit");
            }
            if (i - first == MAX_PAGE_ROADS || vertices + size > MAX_PAGE_POINTS) {
                parts.add(roads.subList(first, i));
                first = i;
                vertices = 0;
            }
            vertices += size;
        }
        parts.add(roads.subList(first, roads.size()));
        List<RoadTilePage> pages = new ArrayList<>(parts.size());
        for (int i = 0; i < parts.size(); i++) pages.add(new RoadTilePage(i, parts.size(), parts.get(i), tile.maxDhRoadDetail()));
        return List.copyOf(pages);
    }
}
