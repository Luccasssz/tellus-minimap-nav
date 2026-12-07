package com.yucareux.tellusminimap.platform.neoforge1211;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.compat.ClientRenderTimeCompat;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapOverlay;
import com.yucareux.tellusminimap.client.runtime.TellusMinimapClientRuntime;
import com.yucareux.tellusminimap.common.network.ClientInboundBridge;
import com.yucareux.tellusminimap.common.network.ClientNetworkBridge;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.platform.neoforge1211.network.NeoForgeTeleportPayload;
import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.common.road.ClientRoadTiles;
import com.yucareux.tellusminimap.common.road.RoadTile;
import com.yucareux.tellusminimap.platform.neoforge1211.network.RoadPagePayload;
import com.yucareux.tellusminimap.platform.neoforge1211.network.RoadRequestPayload;
import com.yucareux.tellusminimap.platform.neoforge1211.traffic.TrafficBridge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/** Physical-client NeoForge 1.21.1 adapter. */
@Mod(value = TellusMinimap.MOD_ID, dist = Dist.CLIENT)
public final class TellusMinimapNeoForgeClient1211 {
    private static TellusMinimapOverlay overlay;
    private static KeyMapping openMap;

    public TellusMinimapNeoForgeClient1211(IEventBus modBus) {
        overlay = TellusMinimapClientRuntime.initialize(FMLPaths.GAMEDIR.get(), FMLPaths.CONFIGDIR.get());
        openMap = TellusMinimapClientRuntime.createOpenMapKey();

        ClientInboundBridge.install(new ClientInboundBridge.Sink() {
            @Override public void worldInfo(WorldInfoData data) { TellusMinimapClientRuntime.worldInfo(data, overlay); }
            @Override public void playerPositions(PlayerPositionsUpdate update) { TellusMinimapClientRuntime.playerPositions(update); }
        });
        ClientNetworkBridge.install(new ClientNetworkBridge.Transport() {
            @Override public boolean canTeleport() {
                var connection = Minecraft.getInstance().getConnection();
                return connection != null && connection.hasChannel(NeoForgeTeleportPayload.TYPE);
            }
            @Override public void sendTeleport(TeleportRequest request) {
                if (canTeleport()) PacketDistributor.sendToServer(new NeoForgeTeleportPayload(request));
            }
        });

        modBus.addListener(TellusMinimapNeoForgeClient1211::registerKeys);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient1211::renderHud);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient1211::clientTickStart);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient1211::clientTickEnd);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient1211::screenInit);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient1211::loggedOut);
    }

    private static void registerKeys(RegisterKeyMappingsEvent event) { event.register(openMap); }
    private static void renderHud(RenderGuiEvent.Post event) {
        overlay.render(event.getGuiGraphics(), ClientRenderTimeCompat.partialTick(event.getPartialTick()));
    }
    private static void clientTickStart(ClientTickEvent.Pre event) {
        Minecraft client = Minecraft.getInstance();
        var level = client.level;
        var connection = client.getConnection();
        boolean active = client.player != null && level != null && ClientGeoState.isTellusWorld() && connection != null
            && connection.hasChannel(RoadRequestPayload.TYPE) && connection.hasChannel(RoadPagePayload.TYPE);
        ClientRoadTiles.beginTick(level, active ? (token, x, z) -> PacketDistributor.sendToServer(
                new RoadRequestPayload(level.dimension().location(), token, x, z)) : null,
            active ? RoadTile.index(client.player.getX()) : 0, active ? RoadTile.index(client.player.getZ()) : 0);
        TellusMinimapClientRuntime.startClientTick(client, openMap);
    }
    private static void clientTickEnd(ClientTickEvent.Post event) {
        TellusMinimapClientRuntime.endClientTick(Minecraft.getInstance());
    }
    private static void screenInit(ScreenEvent.Init.Post event) {
        TellusMinimapClientRuntime.screenInitialized(Minecraft.getInstance(), event.getScreen());
    }
    private static void loggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
        TrafficBridge.disconnect();
        ClientRoadTiles.clear();
        TellusMinimapClientRuntime.disconnected(overlay);
    }
}
