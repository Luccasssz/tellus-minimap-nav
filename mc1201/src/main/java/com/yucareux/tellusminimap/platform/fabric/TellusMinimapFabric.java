package com.yucareux.tellusminimap.platform.fabric;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import com.yucareux.tellusminimap.network.PlayerPositionsPayload;
import com.yucareux.tellusminimap.network.ServerNetworkBridge;
import com.yucareux.tellusminimap.network.TeleportPayload;
import com.yucareux.tellusminimap.network.WorldInfoPayload;
import com.yucareux.tellusminimap.server.TellusMinimapServerRuntime;
import com.yucareux.tellusminimap.server.command.RadarPrivacyCommand;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;

/** Fabric 1.20.1 adapter. Shared server logic lives in TellusMinimapServerRuntime. */
public final class TellusMinimapFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        RuntimePaths.configure(FabricLoader.getInstance().getGameDir(), FabricLoader.getInstance().getConfigDir());
        TellusMinimapServerRuntime.configure(RuntimePaths.configDir());

        ServerNetworkBridge.install(new ServerNetworkBridge.Transport() {
            @Override public boolean canSendWorldInfo(ServerPlayer player) {
                return ServerPlayNetworking.canSend(player, WorldInfoPayload.TYPE);
            }
            @Override public void sendWorldInfo(ServerPlayer player, WorldInfoData data) {
                ServerPlayNetworking.send(player, WorldInfoPayload.from(data));
            }
            @Override public boolean canSendPlayerPositions(ServerPlayer player) {
                return ServerPlayNetworking.canSend(player, PlayerPositionsPayload.TYPE);
            }
            @Override public void sendPlayerPositions(ServerPlayer player, PlayerPositionsUpdate update) {
                ServerPlayNetworking.send(player, PlayerPositionsPayload.from(update));
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(TeleportPayload.TYPE, (payload, player, responseSender) ->
            player.serverLevel().getServer().execute(() -> TellusMinimapServerRuntime.handleTeleport(player, payload.request()))
        );
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> RadarPrivacyCommand.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> TellusMinimapServerRuntime.serverStarted());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> TellusMinimapServerRuntime.serverStopping());
        ServerTickEvents.END_SERVER_TICK.register(TellusMinimapServerRuntime::endServerTick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> TellusMinimapServerRuntime.playerJoined(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> TellusMinimapServerRuntime.playerDisconnected(handler.getPlayer()));
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> TellusMinimapServerRuntime.playerWorldChanged(player));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> TellusMinimapServerRuntime.playerRespawned(newPlayer));

        TellusMinimap.LOGGER.info("Tellus Minimap initialized on Minecraft 1.20.1 Fabric.");
    }
}
