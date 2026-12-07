package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import com.yucareux.tellusminimap.common.road.ClientRoadTiles;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import com.yucareux.tellusminimap.common.road.RoadRouter;
import com.yucareux.tellusminimap.common.road.RoadTile;
import com.yucareux.tellusminimap.geo.EarthProjection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Client-thread route lifecycle. The worker only receives immutable snapshots and plain coordinates. */
public final class ClientRoadNavigation {
    private static final int MAX_TILE_DISTANCE = ClientRoadTiles.MAX_DISTANCE_TILES;
    private static final int RECALCULATE_TICKS = 20;
    private static final double MAX_SNAP_BLOCKS = 64;
    private static final Executor WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Tellus road routing");
        t.setDaemon(true);
        return t;
    });

    private enum Status { IDLE, LOADING, INCOMPLETE, OUT_OF_RANGE, NO_ROUTE, FOUND, ERROR }
    private record TilePos(int x, int z) {}
    private static Status status = Status.IDLE;
    private static Set<TilePos> corridor = Set.of();
    private static TilePos originTile;
    private static List<SlippyMapPoint> line = List.of();
    private static long blocks;
    private static int tick, nextAttempt, lastProgress, mostTiles;
    private static long epoch, requestedEpoch, revision = -1;
    private static Object level;
    private static double lastX = Double.NaN, lastZ, lastY, goalX = Double.NaN, goalZ;
    private static CompletableFuture<RoadRouter.Route> job;
    private static boolean requestedComplete;

    private ClientRoadNavigation() {}

    public static List<SlippyMapPoint> line() { return line; }

    public static Component description() {
        if (status == Status.IDLE) return null;
        return Component.translatable("gui.tellus_minimap.road_route." + status.name().toLowerCase(java.util.Locale.ROOT), blocks);
    }

    static void reset() {
        epoch++;
        line = List.of();
        status = Status.IDLE;
        level = null;
        goalX = Double.NaN;
        lastX = Double.NaN;
        originTile = null;
        corridor = Set.of();
        revision = -1;
        nextAttempt = tick;
        lastProgress = tick;
        mostTiles = 0;
        // Retain the in-flight handle so repeated clicks never queue more than one calculation.
    }

    static void tick(Minecraft client, ClientMapNavigationState.GeoMarker target) {
        tick++;
        if (client == null || client.player == null || target == null || !ClientGeoState.isTellusWorld() || !ClientRoadTiles.available()) {
            if (level != null) reset();
            return;
        }
        double scale = ClientGeoState.worldScale();
        double x = EarthProjection.longitudeToBlockX(target.longitude(), scale, ClientGeoState.originLongitude());
        double z = EarthProjection.latToBlockZ(target.latitude(), scale, ClientGeoState.projectionMode(), ClientGeoState.originLatitude());
        if (level != client.level || x != goalX || z != goalZ) {
            reset();
            level = client.level;
            goalX = x;
            goalZ = z;
            status = Status.LOADING;
        }

        double px = client.player.getX(), py = client.player.getY(), pz = client.player.getZ();
        TilePos origin = new TilePos(RoadTile.index(px), RoadTile.index(pz));
        TilePos end = new TilePos(RoadTile.index(x), RoadTile.index(z));
        if (Math.abs(origin.x - end.x) > MAX_TILE_DISTANCE || Math.abs(origin.z - end.z) > MAX_TILE_DISTANCE) {
            if (status != Status.OUT_OF_RANGE) {
                epoch++;
                status = Status.OUT_OF_RANGE;
                line = List.of();
                originTile = null;
                revision = -1;
            }
            return;
        }
        if (!origin.equals(originTile)) {
            originTile = origin;
            corridor = corridor(origin, end);
            lastProgress = tick;
            mostTiles = 0;
            revision = -1;
            if (status != Status.FOUND) status = Status.LOADING;
        }
        if (tick % 5 == 0) {
            for (TilePos tile : corridor) ClientRoadTiles.request(tile.x, tile.z);
        }

        if (job != null) {
            if (!job.isDone()) return;
            try {
                RoadRouter.Route route = job.join();
                if (requestedEpoch == epoch) publish(route, requestedComplete);
            } catch (CompletionException e) {
                if (requestedEpoch == epoch) {
                    status = Status.ERROR;
                    line = List.of();
                }
            } finally {
                job = null;
            }
        }
        if (status == Status.LOADING && tick - lastProgress >= 600) status = Status.INCOMPLETE;
        if (tick < nextAttempt) return;
        long current = ClientRoadTiles.revision();
        if (current == revision && Math.hypot(px - lastX, pz - lastZ) < 12 && Math.abs(py - lastY) < 6) return;
        lastX = px;
        lastY = py;
        lastZ = pz;
        revision = current;
        nextAttempt = tick + RECALCULATE_TICKS;
        List<RoadTile> tiles = ClientRoadTiles.snapshot().stream()
            .filter(t -> corridor.contains(new TilePos(t.tileX(), t.tileZ()))).toList();
        if (tiles.size() > mostTiles) {
            mostTiles = tiles.size();
            lastProgress = tick;
        }
        if (tiles.isEmpty()) {
            status = loadingStatus();
            line = List.of();
            return;
        }
        requestedComplete = tiles.size() == corridor.size();
        requestedEpoch = epoch;
        RoadPoint player = new RoadPoint(px, py, pz);
        job = CompletableFuture.supplyAsync(() -> RoadRouter.find(tiles, player, x, z, MAX_SNAP_BLOCKS), WORKER);
    }

    private static Status loadingStatus() {
        return tick - lastProgress >= 600 ? Status.INCOMPLETE : Status.LOADING;
    }

    private static void publish(RoadRouter.Route route, boolean complete) {
        if (route == null) {
            status = complete ? Status.NO_ROUTE : loadingStatus();
            line = List.of();
            return;
        }
        status = Status.FOUND;
        blocks = Math.round(route.blocks());
        double scale = ClientGeoState.worldScale();
        line = route.points().stream().map(p -> new SlippyMapPoint(
            EarthProjection.blockZToLat(p.z(), scale, ClientGeoState.projectionMode(), ClientGeoState.originLatitude()),
            EarthProjection.blockXToLongitude(p.x(), scale, ClientGeoState.originLongitude()))).toList();
    }

    /** Load the direct corridor first, followed by one tile on either side for turns and detours. */
    private static Set<TilePos> corridor(TilePos a, TilePos b) {
        Set<TilePos> direct = new LinkedHashSet<>();
        direct.add(a);
        direct.add(b);
        int steps = 2 * Math.max(Math.abs(b.x - a.x), Math.abs(b.z - a.z));
        for (int i = 1; i < steps; i++) {
            double t = i / (double)steps;
            direct.add(new TilePos(a.x + (int)Math.round((b.x - a.x) * t), a.z + (int)Math.round((b.z - a.z) * t)));
        }
        Set<TilePos> result = new LinkedHashSet<>(direct);
        for (TilePos p : direct) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    TilePos tile = new TilePos(p.x + dx, p.z + dz);
                    if (Math.abs(tile.x - a.x) <= MAX_TILE_DISTANCE && Math.abs(tile.z - a.z) <= MAX_TILE_DISTANCE) result.add(tile);
                }
            }
        }
        return result;
    }
}
