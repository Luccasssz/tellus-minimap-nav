package com.yucareux.tellusminimap.platform.neoforge1211;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.ClientInboundBridge;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import com.yucareux.tellusminimap.network.ServerNetworkBridge;
import com.yucareux.tellusminimap.platform.neoforge1211.network.NeoForgePlayerPositionsPayload;
import com.yucareux.tellusminimap.platform.neoforge1211.network.NeoForgeTeleportPayload;
import com.yucareux.tellusminimap.platform.neoforge1211.network.NeoForgeWorldInfoPayload;
import com.yucareux.tellusminimap.server.TellusMinimapServerRuntime;
import com.yucareux.tellusminimap.server.command.RadarPrivacyCommand;
import com.yucareux.tellusminimap.common.road.ClientRoadTiles;
import com.yucareux.tellusminimap.platform.neoforge1211.network.RoadPagePayload;
import com.yucareux.tellusminimap.platform.neoforge1211.network.RoadRequestPayload;
import com.yucareux.tellusminimap.platform.neoforge1211.road.ServerRoadTiles;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** NeoForge 1.21.1 adapter. */
@Mod(TellusMinimap.MOD_ID)
public final class TellusMinimapNeoForge1211 {
    private static final String PROTOCOL = "3";

    public TellusMinimapNeoForge1211(IEventBus modBus) {
        RuntimePaths.configure(FMLPaths.GAMEDIR.get(), FMLPaths.CONFIGDIR.get());
        TellusMinimapServerRuntime.configure(RuntimePaths.configDir());
        modBus.addListener(TellusMinimapNeoForge1211::registerPayloads);

        ServerNetworkBridge.install(new ServerNetworkBridge.Transport() {
            @Override public boolean canSendWorldInfo(ServerPlayer player) { return canSendTo(player, NeoForgeWorldInfoPayload.TYPE); }
            @Override public void sendWorldInfo(ServerPlayer player, WorldInfoData data) {
                PacketDistributor.sendToPlayer(player, new NeoForgeWorldInfoPayload(data));
            }
            @Override public boolean canSendPlayerPositions(ServerPlayer player) { return canSendTo(player, NeoForgePlayerPositionsPayload.TYPE); }
            @Override public void sendPlayerPositions(ServerPlayer player, PlayerPositionsUpdate update) {
                PacketDistributor.sendToPlayer(player, new NeoForgePlayerPositionsPayload(update));
            }
        });

        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::registerCommands);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::serverStarted);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::serverStopping);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::serverTick);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::playerJoined);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::playerDisconnected);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::playerChangedDimension);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge1211::playerRespawned);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.Clone event) -> {
            if (event.getOriginal() instanceof ServerPlayer old) ServerRoadTiles.forget(old);
        });
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> {
            if (event.getLevel() instanceof ServerLevel level) ServerRoadTiles.unload(level);
        });
        TellusMinimap.LOGGER.info("Tellus Minimap initialized on Minecraft 1.21.1 NeoForge.");
    }

    private static boolean canSendTo(ServerPlayer player, net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<?> type) {
        return player != null && player.connection != null && player.connection.hasChannel(type);
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL).optional();
        registrar.playToClient(NeoForgeWorldInfoPayload.TYPE, NeoForgeWorldInfoPayload.CODEC,
            (payload, context) -> ClientInboundBridge.worldInfo(payload.data()));
        registrar.playToClient(NeoForgePlayerPositionsPayload.TYPE, NeoForgePlayerPositionsPayload.CODEC,
            (payload, context) -> ClientInboundBridge.playerPositions(payload.data()));
        PayloadRegistrar roads = event.registrar("roads-1").optional();
        roads.playToServer(RoadRequestPayload.TYPE, RoadRequestPayload.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) ServerRoadTiles.request(player, payload);
        });
        roads.playToClient(RoadPagePayload.TYPE, RoadPagePayload.CODEC, (payload, context) ->
            ClientRoadTiles.receive(payload.token(), payload.x(), payload.z(), payload.page()));
        registrar.playToServer(NeoForgeTeleportPayload.TYPE, NeoForgeTeleportPayload.CODEC,
            TellusMinimapNeoForge1211::handleTeleport);
    }

    private static void handleTeleport(NeoForgeTeleportPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            TellusMinimapServerRuntime.handleTeleport(player, payload.request());
        }
    }

    private static void registerCommands(RegisterCommandsEvent event) { RadarPrivacyCommand.register(event.getDispatcher()); }
    private static void serverStarted(ServerStartedEvent event) { TellusMinimapServerRuntime.serverStarted(); }
    private static void serverStopping(ServerStoppingEvent event) {
        ServerRoadTiles.stop();
        TellusMinimapServerRuntime.serverStopping();
    }
    private static void serverTick(ServerTickEvent.Post event) {
        TellusMinimapServerRuntime.endServerTick(event.getServer());
        ServerRoadTiles.tick();
    }
    private static void playerJoined(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) TellusMinimapServerRuntime.playerJoined(player);
    }
    private static void playerDisconnected(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerRoadTiles.forget(player);
            TellusMinimapServerRuntime.playerDisconnected(player);
        }
    }
    private static void playerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerRoadTiles.forget(player);
            TellusMinimapServerRuntime.playerWorldChanged(player);
        }
    }
    private static void playerRespawned(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerRoadTiles.forget(player);
            TellusMinimapServerRuntime.playerRespawned(player);
        }
    }
}
