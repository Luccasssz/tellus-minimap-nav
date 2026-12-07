package com.yucareux.tellusminimap.platform.neoforge1211.road;

import com.yucareux.tellusminimap.common.road.ClientRoadTiles;
import com.yucareux.tellusminimap.common.road.RoadTile;
import com.yucareux.tellusminimap.common.road.RoadTileCache;
import com.yucareux.tellusminimap.common.road.RoadTilePage;
import com.yucareux.tellusminimap.platform.neoforge1211.network.RoadPagePayload;
import com.yucareux.tellusminimap.platform.neoforge1211.network.RoadRequestPayload;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server thread owns the queues. Workers have no player or network references. */
public final class ServerRoadTiles {
    private static final Map<ServerLevel, Optional<RoadTileCache>> worlds = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Requests> clients = new IdentityHashMap<>();

    private static final class Transfer {
        final RoadRequestPayload request;
        final CompletableFuture<List<RoadTilePage>> pages;
        int next;
        Transfer(RoadRequestPayload request, CompletableFuture<List<RoadTilePage>> pages) {
            this.request = request;
            this.pages = pages;
        }
    }
    private static final class Requests {
        final List<Transfer> transfers = new ArrayList<>(4);
        int budget = 8;
        int ticks;
    }

    private ServerRoadTiles() {}
    public static void request(ServerPlayer player, RoadRequestPayload request) {
        ServerLevel level = player.serverLevel();
        if (!level.dimension().location().equals(request.dimension()) || !inRange(player, request)
                || !player.connection.hasChannel(RoadPagePayload.TYPE)) return;
        Requests requests = clients.computeIfAbsent(player, key -> new Requests());
        if (requests.budget == 0) return;
        requests.budget--;
        var transfers = requests.transfers;
        if (transfers.size() >= 4 || transfers.stream().anyMatch(t -> t.request.token() == request.token())) {
            send(player, request, null);
            return;
        }
        Optional<RoadTileCache> cache = worlds.computeIfAbsent(level, world ->
            TellusRoadSource.forGenerator(world.getChunkSource().getGenerator()).map(source -> new RoadTileCache(source::load)));
        if (cache.isEmpty()) {
            send(player, request, null);
            return;
        }
        var pages = cache.get().request(request.x(), request.z()).thenApply(RoadTilePage::split);
        transfers.add(new Transfer(request, pages));
    }

    private static boolean inRange(ServerPlayer player, RoadRequestPayload req) {
        return Math.abs((long)req.x() - RoadTile.index(player.getX())) <= ClientRoadTiles.MAX_DISTANCE_TILES
            && Math.abs((long)req.z() - RoadTile.index(player.getZ())) <= ClientRoadTiles.MAX_DISTANCE_TILES;
    }

    public static void tick() {
        clients.forEach((player, requests) -> {
            if (++requests.ticks % 5 == 0) requests.budget = Math.min(8, requests.budget + 4);
            var it = requests.transfers.iterator();
            while (it.hasNext()) {
                Transfer transfer = it.next();
                RoadRequestPayload req = transfer.request;
                if (!player.level().dimension().location().equals(req.dimension()) || !inRange(player, req)) {
                    it.remove();
                    continue;
                }
                if (!transfer.pages.isDone()) continue;
                if (transfer.pages.isCompletedExceptionally()) {
                    send(player, req, null);
                    it.remove();
                } else {
                    List<RoadTilePage> pages = transfer.pages.join();
                    send(player, req, pages.get(transfer.next++));
                    if (transfer.next == pages.size()) it.remove();
                }
                break; // Bound bandwidth to one completed page per player per tick.
            }
        });
    }

    private static void send(ServerPlayer player, RoadRequestPayload req, RoadTilePage page) {
        PacketDistributor.sendToPlayer(player, new RoadPagePayload(req.token(), req.x(), req.z(), page));
    }
    public static void forget(ServerPlayer player) { clients.remove(player); }
    public static void unload(ServerLevel level) {
        var cache = worlds.remove(level);
        if (cache != null) cache.ifPresent(RoadTileCache::close);
        clients.keySet().removeIf(player -> player.serverLevel() == level);
    }
    public static void stop() {
        clients.clear();
        worlds.values().forEach(cache -> cache.ifPresent(RoadTileCache::close));
        worlds.clear();
    }
}
