package com.yucareux.tellusminimap.common.road;

import java.util.List;

/** Regression fixtures for real tile seams, ramps, T-junctions and snaps inside a road segment. */
public final class RoadRouterChecks {
    public static void main(String[] args) {
        Road main = road("main", 0, p(10, 0, 20), p(100, 0, 20));
        Road side = road("side", 0, p(60, 0, 20), p(60, 0, 90));
        List<RoadTile> local = List.of(new RoadTile(0, 0, List.of(main, side)));
        checkRoute(local, p(21, 0, 21), 80, 21, 59);
        checkRoute(local, p(80, 0, 19), 21, 19, 59);
        checkRoute(local, p(14, 0, 20), 60, 83, 109);
        checkRoute(local, p(60, 0, 40), 60, 40, 0);
        checkAbsent(local, p(20, 0, 20), 200, 220);

        Road west = road("west", 0, p(-25, 5, 18), p(0, 5, 18));
        Road east = road("east", 0, p(0, 5, 18), p(20, 5, 18));
        checkRoute(List.of(new RoadTile(-1, 0, List.of(west)), new RoadTile(0, 0, List.of(east))),
            p(-17, 5, 18), 12, 18, 29);

        Road lower = road("lower", 0, p(20, 10, 50), p(50, 10, 50), p(80, 10, 50));
        for (int layer : List.of(-1, 1)) {
            // Even co-located intermediate samples on different decks do not create a turn.
            Road upper = road("crossing", layer, p(50, 10, 25), p(50, 10, 50), p(50, 10, 80));
            checkAbsent(List.of(new RoadTile(0, 0, List.of(lower, upper))), p(22, 10, 50), 50, 75);
            Road ramp = road("ramp", layer, p(60, 10, 50), p(60, 10, 90));
            checkRoute(List.of(new RoadTile(0, 0, List.of(lower, ramp))), p(42, 10, 50), 60, 82, 50);
        }
        Road high = road("high", 1, p(20, 22, 50), p(80, 22, 50), p(80, 22, 75));
        checkRoute(List.of(new RoadTile(0, 0, List.of(lower, high))), p(40, 22, 50), 80, 72, 62);
        checkAbsent(List.of(new RoadTile(0, 0, List.of(lower, high))), p(40, 10, 50), 80, 72);
        // A tile cut through a bridge is not a ramp even if another deck coincides there.
        Road clipped = road("clipped", 1, p(480, 5, 12), p(512, 5, 12));
        Road belowSeam = road("below", 0, p(512, 5, 8), p(512, 5, 30));
        checkAbsent(List.of(new RoadTile(0, 0, List.of(clipped)), new RoadTile(1, 0, List.of(belowSeam))),
            p(480, 5, 12), 512, 30);
        System.out.println("RoadRouterChecks passed");
    }

    private static RoadPoint p(double x, double y, double z) { return new RoadPoint(x, y, z); }

    private static Road road(String id, int layer, RoadPoint... points) {
        return new Road(id, 0, "residential", layer > 0, layer < 0, 4, 2, List.of(points));
    }

    private static void checkRoute(List<RoadTile> tiles, RoadPoint from, double x, double z, double blocks) {
        RoadRouter.Route route = RoadRouter.find(tiles, from, x, z, 4);
        if (route == null || Math.abs(route.blocks() - blocks) > 1e-6) {
            throw new AssertionError("Expected " + blocks + " blocks, got " + route);
        }
    }

    private static void checkAbsent(List<RoadTile> tiles, RoadPoint from, double x, double z) {
        if (RoadRouter.find(tiles, from, x, z, 4) != null) throw new AssertionError("Unexpected connection at " + x + ", " + z);
    }
}
