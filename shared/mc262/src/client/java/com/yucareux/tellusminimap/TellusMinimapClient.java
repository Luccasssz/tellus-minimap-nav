package com.yucareux.tellusminimap;

import com.yucareux.tellusminimap.client.minimap.TellusMinimapOverlay;
import com.yucareux.tellusminimap.client.runtime.TellusMinimapClientRuntime;
import com.yucareux.tellusminimap.common.network.ClientNetworkBridge;
import com.yucareux.tellusminimap.network.PlayerPositionsPayload;
import com.yucareux.tellusminimap.network.TeleportPayload;
import com.yucareux.tellusminimap.network.WorldInfoPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Fabric 1.20.1 client adapter. */
public final class TellusMinimapClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricLoader loader = FabricLoader.getInstance();
        TellusMinimapOverlay overlay = TellusMinimapClientRuntime.initialize(loader.getGameDir(), loader.getConfigDir());
        KeyMapping openMap = KeyBindingHelper.registerKeyBinding(TellusMinimapClientRuntime.createOpenMapKey());

        ClientNetworkBridge.install(new ClientNetworkBridge.Transport() {
            @Override public boolean canTeleport() { return ClientPlayNetworking.canSend(TeleportPayload.TYPE); }
            @Override public void sendTeleport(com.yucareux.tellusminimap.common.network.TeleportRequest request) {
                ClientPlayNetworking.send(new TeleportPayload(request));
            }
        });

        HudRenderCallback.EVENT.register(overlay::render);
        ClientTickEvents.START_CLIENT_TICK.register(client -> TellusMinimapClientRuntime.startClientTick(client, openMap));
        ClientTickEvents.END_CLIENT_TICK.register(TellusMinimapClientRuntime::endClientTick);
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> TellusMinimapClientRuntime.screenInitialized(client, screen));

        ClientPlayNetworking.registerGlobalReceiver(WorldInfoPayload.TYPE, (payload, player, responseSender) ->
            Minecraft.getInstance().execute(() -> TellusMinimapClientRuntime.worldInfo(payload.data(), overlay))
        );
        ClientPlayNetworking.registerGlobalReceiver(PlayerPositionsPayload.TYPE, (payload, player, responseSender) ->
            Minecraft.getInstance().execute(() -> TellusMinimapClientRuntime.playerPositions(payload.data()))
        );
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            TellusMinimapClientRuntime.disconnected(overlay);
        });
    }
}
