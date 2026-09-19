package com.yucareux.tellusminimap.platform.neoforge12111;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.compat.ClientRenderTimeCompat;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapOverlay;
import com.yucareux.tellusminimap.client.runtime.TellusMinimapClientRuntime;
import com.yucareux.tellusminimap.common.network.ClientInboundBridge;
import com.yucareux.tellusminimap.common.network.ClientNetworkBridge;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.platform.neoforge12111.network.NeoForgeTeleportPayload;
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
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/** Physical-client NeoForge 1.21.11 adapter. */
@Mod(value = TellusMinimap.MOD_ID, dist = Dist.CLIENT)
public final class TellusMinimapNeoForgeClient12111 {
    private static TellusMinimapOverlay overlay;
    private static KeyMapping openMap;

    public TellusMinimapNeoForgeClient12111(IEventBus modBus) {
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
                if (canTeleport()) ClientPacketDistributor.sendToServer(new NeoForgeTeleportPayload(request));
            }
        });

        modBus.addListener(TellusMinimapNeoForgeClient12111::registerKeys);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient12111::renderHud);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient12111::clientTickStart);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient12111::clientTickEnd);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient12111::screenInit);
        NeoForge.EVENT_BUS.addListener(TellusMinimapNeoForgeClient12111::loggedOut);
    }

    private static void registerKeys(RegisterKeyMappingsEvent event) { event.register(openMap); }
    private static void renderHud(RenderGuiEvent.Post event) {
        overlay.render(event.getGuiGraphics(), ClientRenderTimeCompat.partialTick(event.getPartialTick()));
    }
    private static void clientTickStart(ClientTickEvent.Pre event) {
        TellusMinimapClientRuntime.startClientTick(Minecraft.getInstance(), openMap);
    }
    private static void clientTickEnd(ClientTickEvent.Post event) {
        TellusMinimapClientRuntime.endClientTick(Minecraft.getInstance());
    }
    private static void screenInit(ScreenEvent.Init.Post event) {
        TellusMinimapClientRuntime.screenInitialized(Minecraft.getInstance(), event.getScreen());
    }
    private static void loggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
        TellusMinimapClientRuntime.disconnected(overlay);
    }
}
