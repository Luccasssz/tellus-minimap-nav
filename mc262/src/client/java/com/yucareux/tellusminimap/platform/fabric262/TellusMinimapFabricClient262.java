package com.yucareux.tellusminimap.platform.fabric262;

import com.yucareux.tellusminimap.client.compat.ClientRenderTimeCompat;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapOverlay;
import com.yucareux.tellusminimap.client.runtime.TellusMinimapClientRuntime;
import com.yucareux.tellusminimap.common.network.ClientNetworkBridge;
import com.yucareux.tellusminimap.platform.fabric262.network.PlayerPositionsPayload262;
import com.yucareux.tellusminimap.platform.fabric262.network.TeleportPayload262;
import com.yucareux.tellusminimap.platform.fabric262.network.WorldInfoPayload262;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import com.yucareux.tellusminimap.TellusMinimap;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;

/** Fabric 26.2 client adapter. */
public final class TellusMinimapFabricClient262 implements ClientModInitializer {
   @Override public void onInitializeClient() {
      FabricLoader loader = FabricLoader.getInstance();
      TellusMinimapOverlay overlay = TellusMinimapClientRuntime.initialize(loader.getGameDir(), loader.getConfigDir());
      KeyMapping openMap = KeyMappingHelper.registerKeyMapping(TellusMinimapClientRuntime.createOpenMapKey());

      ClientNetworkBridge.install(new ClientNetworkBridge.Transport() {
         @Override public boolean canTeleport() { return ClientPlayNetworking.canSend(TeleportPayload262.TYPE); }
         @Override public void sendTeleport(com.yucareux.tellusminimap.common.network.TeleportRequest request) {
            ClientPlayNetworking.send(new TeleportPayload262(request));
         }
      });

      HudElementRegistry.addLast(TellusMinimap.id("minimap"), (graphics, tickCounter) -> overlay.extractRenderState(graphics, ClientRenderTimeCompat.partialTick(tickCounter)));
      ClientTickEvents.START_CLIENT_TICK.register(client -> TellusMinimapClientRuntime.startClientTick(client, openMap));
      ClientTickEvents.END_CLIENT_TICK.register(TellusMinimapClientRuntime::endClientTick);
      ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> TellusMinimapClientRuntime.screenInitialized(client, screen));

      ClientPlayNetworking.registerGlobalReceiver(WorldInfoPayload262.TYPE, (payload, context) ->
         TellusMinimapClientRuntime.worldInfo(payload.data(), overlay)
      );
      ClientPlayNetworking.registerGlobalReceiver(PlayerPositionsPayload262.TYPE, (payload, context) ->
         TellusMinimapClientRuntime.playerPositions(payload.data())
      );
      ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
         TellusMinimapClientRuntime.disconnected(overlay);
      });
   }
}
