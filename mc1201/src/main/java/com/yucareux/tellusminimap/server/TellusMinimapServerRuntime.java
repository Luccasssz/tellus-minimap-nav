package com.yucareux.tellusminimap.server;

import com.yucareux.tellusminimap.common.network.TeleportRequest;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.compat.TellusWorldBridge;
import com.yucareux.tellusminimap.compat.ServerMinecraftCompat;
import com.yucareux.tellusminimap.network.ServerNetworkBridge;
import com.yucareux.tellusminimap.player.PlayerPositionBroadcaster;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Shared server lifecycle and capability logic; loaders only wire their event/network APIs into this class. */
public final class TellusMinimapServerRuntime {
    private static final Map<UUID, Boolean> LAST_TELEPORT_PERMISSION = new HashMap<>();
    private static final Map<UUID, Long> LAST_TELEPORT_NANOS = new HashMap<>();
    private static final long TELEPORT_COOLDOWN_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
    private static int capabilityRefreshTicks;

    private TellusMinimapServerRuntime() {}

    public static void configure(Path configDir) {
        PlayerPositionBroadcaster.configure(configDir);
    }

    public static void serverStarted() {
        LAST_TELEPORT_PERMISSION.clear();
        LAST_TELEPORT_NANOS.clear();
        capabilityRefreshTicks = 0;
        PlayerPositionBroadcaster.reset();
    }

    public static void serverStopping() {
        LAST_TELEPORT_PERMISSION.clear();
        LAST_TELEPORT_NANOS.clear();
        capabilityRefreshTicks = 0;
        PlayerPositionBroadcaster.reset();
    }

    public static void endServerTick(MinecraftServer server) {
        if (server == null) return;
        PlayerPositionBroadcaster.tick(server);
        refreshTeleportCapabilities(server);
    }

    public static void playerJoined(ServerPlayer player) {
        if (player == null) return;
        sendWorldInfo(player);
        PlayerPositionBroadcaster.sendNow(player);
    }

    public static void playerDisconnected(ServerPlayer player) {
        if (player == null) return;
        LAST_TELEPORT_PERMISSION.remove(player.getUUID());
        LAST_TELEPORT_NANOS.remove(player.getUUID());
        PlayerPositionBroadcaster.forget(player.getUUID());
    }

    public static void playerWorldChanged(ServerPlayer player) {
        if (player == null) return;
        sendWorldInfo(player);
        PlayerPositionBroadcaster.sendNow(player);
    }

    public static void playerRespawned(ServerPlayer player) {
        playerWorldChanged(player);
    }

    public static void handleTeleport(ServerPlayer player, TeleportRequest request) {
        if (player == null || request == null || !request.valid()) return;
        if (!ServerMinecraftCompat.canTeleport(player)) {
            player.sendSystemMessage(Component.translatable("message.tellus_minimap.teleport.no_permission"));
            return;
        }
        if (!TellusWorldBridge.isTellusWorld(ServerMinecraftCompat.level(player))) {
            player.sendSystemMessage(Component.translatable("message.tellus_minimap.teleport.tellus_world_only"));
            return;
        }
        long now = System.nanoTime();
        Long previous = LAST_TELEPORT_NANOS.get(player.getUUID());
        if (previous != null && now - previous < TELEPORT_COOLDOWN_NANOS) return;
        LAST_TELEPORT_NANOS.put(player.getUUID(), now);
        TellusWorldBridge.surfaceTarget(ServerMinecraftCompat.level(player), request.latitude(), request.longitude()).ifPresentOrElse(target -> {
            BlockPos pos = target;
            player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        }, () -> player.sendSystemMessage(Component.translatable("message.tellus_minimap.teleport.failed")));
    }

    public static void sendWorldInfo(ServerPlayer player) {
        if (player == null || !ServerNetworkBridge.canSendWorldInfo(player)) return;
        boolean canTeleport = ServerMinecraftCompat.canTeleport(player);
        LAST_TELEPORT_PERMISSION.put(player.getUUID(), canTeleport);
        TellusWorldBridge.worldInfo(ServerMinecraftCompat.level(player)).ifPresentOrElse(
            info -> ServerNetworkBridge.sendWorldInfo(player, new WorldInfoData(
                true,
                info.worldScale(),
                info.spawnLatitude(),
                info.spawnLongitude(),
                info.originLatitude(),
                info.originLongitude(),
                info.projectionMode(),
                canTeleport
            )),
            () -> ServerNetworkBridge.sendWorldInfo(player, WorldInfoData.inactive())
        );
    }

    private static void refreshTeleportCapabilities(MinecraftServer server) {
        if (++capabilityRefreshTicks < 20) return;
        capabilityRefreshTicks = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!ServerNetworkBridge.canSendWorldInfo(player)) continue;
            boolean permission = ServerMinecraftCompat.canTeleport(player);
            Boolean previous = LAST_TELEPORT_PERMISSION.get(player.getUUID());
            if (previous == null || previous.booleanValue() != permission) sendWorldInfo(player);
        }
    }
}
