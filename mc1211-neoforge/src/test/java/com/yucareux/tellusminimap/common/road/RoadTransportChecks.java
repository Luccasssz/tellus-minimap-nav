package com.yucareux.tellusminimap.common.road;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RoadTransportChecks {
    private record Request(long token, int x, int z) {
        void reply(RoadTilePage page) { ClientRoadTiles.receive(token, x, z, page); }
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        var calls = new ArrayList<Request>();
        ClientRoadTiles.Sender send = (id, x, z) -> calls.add(new Request(id, x, z));
        var world = new Object();
        ClientRoadTiles.beginTick(world, send, 0, 0);
        ClientRoadTiles.request(65, 0);
        ClientRoadTiles.request(Integer.MIN_VALUE, Integer.MAX_VALUE);
        check(calls.isEmpty(), "range limit");
        ClientRoadTiles.request(0, 0);
        ClientRoadTiles.request(0, 0);
        check(calls.size() == 1, "deduplicate active request");
        var road = new Road("a", 1, "primary", false, false, 4.5, 2,
            List.of(new RoadPoint(0, 3, 0), new RoadPoint(4, 4, 4)));
        var pages = RoadTilePage.split(new RoadTile(0, 0, Collections.nCopies(513, road), 3));
        check(pages.size() == 2, "page boundary");
        Request first = calls.get(0);
        first.reply(pages.get(0));
        check(ClientRoadTiles.snapshot().isEmpty(), "partial tile visible");
        first.reply(pages.get(1));
        check(ClientRoadTiles.snapshot().get(0).roads().size() == 513, "incomplete tile");
        check(ClientRoadTiles.snapshot().get(0).maxDhRoadDetail() == 3, "lost LOD policy");
        ClientRoadTiles.request(0, 0);
        check(calls.size() == 1, "cached tile requested");
        ClientRoadTiles.request(1, 1);
        Request old = calls.get(1);
        world = new Object();
        ClientRoadTiles.beginTick(world, send, 0, 0);
        ClientRoadTiles.request(1, 1);
        var fresh = calls.get(2);
        old.reply(pages.get(0));
        fresh.reply(pages.get(1));
        check(ClientRoadTiles.snapshot().isEmpty(), "out-of-session or out-of-order data visible");
        ClientRoadTiles.request(1, 1);
        check(calls.size() == 3, "retry backoff ignored");
        for (int i = 0; i < 100; i++) ClientRoadTiles.beginTick(world, send, 0, 0);
        ClientRoadTiles.request(1, 1);
        calls.get(3).reply(new RoadTilePage(0, 1, List.of(), -1));
        check(ClientRoadTiles.snapshot().size() == 1, "empty tile lost");
        ClientRoadTiles.beginTick(null, null, 0, 0);
        check(!ClientRoadTiles.available() && ClientRoadTiles.snapshot().isEmpty(), "logout retained roads");
    }
}
