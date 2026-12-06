package com.yucareux.tellusminimap.platform.neoforge1211.traffic;

import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import java.util.List;

public final class TrafficCoverageChecks {
    public static void main(String[] args) {
        char[] tops = new char[4096];
        tops[(63 << 6) | 1] = 145; // (x=-1,z=3) in a section with two-block columns. World top is 80.
        check(DhCoverage.surface(tops, 7, -1, 3, -64, 1, true, 81) == 80);
        check(Double.isNaN(DhCoverage.surface(tops, 7, 0, 3, -64, 1, true, 81)));
        check(Double.isNaN(DhCoverage.surface(tops, 7, -1, 3, -64, 0, true, 81)));
        check(Double.isNaN(DhCoverage.surface(tops, 7, -1, 3, -64, 1, false, 81)));
        check(Double.isNaN(DhCoverage.surface(tops, 7, -1, 3, -64, 1, true, 56)));
        check(!TrafficRoads.distantRange(240, 240, 8192));
        check(TrafficRoads.distantRange(240.01, 240, 8192));
        check(TrafficRoads.distantRange(6400, 240, 8192));
        check(!TrafficRoads.distantRange(8192.01, 240, 8192));
        var geometry = List.of(new RoadPoint(0, 65, 0), new RoadPoint(128, 81, 0), new RoadPoint(256, 97, 0));
        var road = new Road("w12/0", 12, "primary", true, false, 7, 2, geometry);
        var path = new TrafficRoads.Path(road, 3);
        check(path.count > 0);
        var a = path.sample(0, 157, false);
        var b = path.sample(0, 157, true);
        check(a.equals(path.sample(0, 157, false)));
        check(Math.abs(a.y() - (65 + a.x() / 8)) < 1e-9);
        check(a.z() == -b.z());
        check(a.seed() == path.sample(0, 158, false).seed());
        check(a.x() != path.sample(0, 158, false).x());
        check(TrafficRoads.profile(new Road("t", 13, "primary", false, true, 7, 2, geometry)) == null);
        check(TrafficRoads.profile(new Road("f", 14, "footway", false, false, 2, 1, geometry)) == null);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
