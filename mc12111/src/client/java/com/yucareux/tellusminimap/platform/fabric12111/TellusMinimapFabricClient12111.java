package com.yucareux.tellusminimap.platform.fabric12111;

import com.yucareux.tellusminimap.client.compat.ClientRenderTimeCompat;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapOverlay;
import com.yucareux.tellusminimap.client.runtime.TellusMinimapClientRuntime;
import com.yucareux.tellusminimap.common.network.ClientNetworkBridge;
import com.yucareux.tellusminimap.platform.fabric12111.network.PlayerPositionsPayload12111;
import com.yucareux.tellusminimap.platform.fabric12111.network.TeleportPayload12111;
import com.yucareux.tellusminimap.platform.fabric12111.network.WorldInfoPayload12111;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;

/** Fabric 1.21.11 client adapter. */
public final class TellusMinimapFabricClient12111 implements ClientModInitializer {
   @Override public void onInitializeClient() {
      FabricLoader loader = FabricLoader.getInstance();
      TellusMinimapOverlay overlay = TellusMinimapClientRuntime.initialize(loader.getGameDir(), loader.getConfigDir());
      KeyMapping openMap = KeyBindingHelper.registerKeyBinding(TellusMinimapClientRuntime.createOpenMapKey());

      ClientNetworkBridge.install(new ClientNetworkBridge.Transport() {
         @Override public boolean canTeleport() { return ClientPlayNetworking.canSend(TeleportPayload12111.TYPE); }
         @Override public void sendTeleport(com.yucareux.tellusminimap.common.network.TeleportRequest request) {
            ClientPlayNetworking.send(new TeleportPayload12111(request));
         }
      });

      HudRenderCallback.EVENT.register((graphics, tickCounter) -> overlay.render(graphics, ClientRenderTimeCompat.partialTick(tickCounter)));
      ClientTickEvents.START_CLIENT_TICK.register(client -> TellusMinimapClientRuntime.startClientTick(client, openMap));
      ClientTickEvents.END_CLIENT_TICK.register(TellusMinimapClientRuntime::endClientTick);
      ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> TellusMinimapClientRuntime.screenInitialized(client, screen));

      ClientPlayNetworking.registerGlobalReceiver(WorldInfoPayload12111.TYPE, (payload, context) ->
         TellusMinimapClientRuntime.worldInfo(payload.data(), overlay)
      );
      ClientPlayNetworking.registerGlobalReceiver(PlayerPositionsPayload12111.TYPE, (payload, context) ->
         TellusMinimapClientRuntime.playerPositions(payload.data())
      );
      ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
         TellusMinimapClientRuntime.disconnected(overlay);
      });
   }
}
