package com.yucareux.tellusminimap.platform.neoforge12111;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.ClientInboundBridge;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import com.yucareux.tellusminimap.network.ServerNetworkBridge;
import com.yucareux.tellusminimap.platform.neoforge12111.network.NeoForgePlayerPositionsPayload;
import com.yucareux.tellusminimap.platform.neoforge12111.network.NeoForgeTeleportPayload;
import com.yucareux.tellusminimap.platform.neoforge12111.network.NeoForgeWorldInfoPayload;
import com.yucareux.tellusminimap.server.TellusMinimapServerRuntime;
import com.yucareux.tellusminimap.server.command.RadarPrivacyCommand;
import net.minecraft.server.level.ServerPlayer;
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

/** NeoForge 1.21.11 adapter. */
@Mod(TellusMinimap.MOD_ID)
public final class TellusMinimapNeoForge12111 {
    private static final String PROTOCOL = "3";

    public TellusMinimapNeoForge12111(IEventBus modBus) {
        RuntimePaths.configure(FMLPaths.GAMEDIR.get(), FMLPaths.CONFIGDIR.get());
        TellusMinimapServerRuntime.configure(RuntimePaths.configDir());
        modBus.addListener(TellusMinimapNeoForge12111::registerPayloads);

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

        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::registerCommands);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::serverStarted);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::serverStopping);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::serverTick);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::playerJoined);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::playerDisconnected);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::playerChangedDimension);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForge12111::playerRespawned);
        TellusMinimap.LOGGER.info("Tellus Minimap initialized on Minecraft 1.21.11 NeoForge.");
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
        registrar.playToServer(NeoForgeTeleportPayload.TYPE, NeoForgeTeleportPayload.CODEC,
            TellusMinimapNeoForge12111::handleTeleport);
    }

    private static void handleTeleport(NeoForgeTeleportPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            TellusMinimapServerRuntime.handleTeleport(player, payload.request());
        }
    }

    private static void registerCommands(RegisterCommandsEvent event) { RadarPrivacyCommand.register(event.getDispatcher()); }
    private static void serverStarted(ServerStartedEvent event) { TellusMinimapServerRuntime.serverStarted(); }
    private static void serverStopping(ServerStoppingEvent event) { TellusMinimapServerRuntime.serverStopping(); }
    private static void serverTick(ServerTickEvent.Post event) { TellusMinimapServerRuntime.endServerTick(event.getServer()); }
    private static void playerJoined(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) TellusMinimapServerRuntime.playerJoined(player);
    }
    private static void playerDisconnected(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) TellusMinimapServerRuntime.playerDisconnected(player);
    }
    private static void playerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) TellusMinimapServerRuntime.playerWorldChanged(player);
    }
    private static void playerRespawned(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) TellusMinimapServerRuntime.playerRespawned(player);
    }
}
