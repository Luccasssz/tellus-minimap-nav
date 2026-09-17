package com.yucareux.tellusminimap.platform.forge1201;

import com.yucareux.tellusminimap.client.minimap.TellusMinimapOverlay;
import com.yucareux.tellusminimap.client.runtime.TellusMinimapClientRuntime;
import com.yucareux.tellusminimap.common.network.ClientInboundBridge;
import com.yucareux.tellusminimap.common.network.ClientNetworkBridge;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.platform.forge1201.network.ForgeClientReadyMessage;
import com.yucareux.tellusminimap.platform.forge1201.network.ForgeTeleportMessage;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.loading.FMLPaths;

/** Physical-client Forge 1.20.1 event adapter. */
public final class TellusMinimapForgeClient {
   private static TellusMinimapOverlay overlay;
   private static KeyMapping openMap;

   private TellusMinimapForgeClient() {}

   public static void register(IEventBus modBus) {
      overlay = TellusMinimapClientRuntime.initialize(FMLPaths.GAMEDIR.get(), FMLPaths.CONFIGDIR.get());
      openMap = TellusMinimapClientRuntime.createOpenMapKey();
      ClientInboundBridge.install(new ClientInboundBridge.Sink() {
         @Override public void worldInfo(WorldInfoData data) { TellusMinimapClientRuntime.worldInfo(data, overlay); }
         @Override public void playerPositions(PlayerPositionsUpdate update) { TellusMinimapClientRuntime.playerPositions(update); }
      });
      ClientNetworkBridge.install(new ClientNetworkBridge.Transport() {
         @Override public boolean canTeleport() {
            var connection = Minecraft.getInstance().getConnection();
            return connection != null && TellusMinimapForge.CHANNEL.isRemotePresent(connection.getConnection());
         }
         @Override public void sendTeleport(com.yucareux.tellusminimap.common.network.TeleportRequest request) {
            if (canTeleport()) TellusMinimapForge.CHANNEL.sendToServer(new ForgeTeleportMessage(request));
         }
      });
      modBus.addListener(TellusMinimapForgeClient::registerKeys);
      MinecraftForge.EVENT_BUS.addListener(TellusMinimapForgeClient::renderHud);
      MinecraftForge.EVENT_BUS.addListener(TellusMinimapForgeClient::clientTick);
      MinecraftForge.EVENT_BUS.addListener(TellusMinimapForgeClient::screenInit);
      MinecraftForge.EVENT_BUS.addListener(TellusMinimapForgeClient::loggedIn);
      MinecraftForge.EVENT_BUS.addListener(TellusMinimapForgeClient::loggedOut);
   }

   private static void registerKeys(RegisterKeyMappingsEvent event) { event.register(openMap); }
   private static void renderHud(RenderGuiEvent.Post event) { overlay.render(event.getGuiGraphics(), event.getPartialTick()); }
   private static void clientTick(TickEvent.ClientTickEvent event) {
      if (event.phase == TickEvent.Phase.START) TellusMinimapClientRuntime.startClientTick(Minecraft.getInstance(), openMap);
      else TellusMinimapClientRuntime.endClientTick(Minecraft.getInstance());
   }
   private static void screenInit(ScreenEvent.Init.Post event) {
      TellusMinimapClientRuntime.screenInitialized(Minecraft.getInstance(), event.getScreen());
   }
   private static void loggedIn(ClientPlayerNetworkEvent.LoggingIn event) {
      if (TellusMinimapForge.CHANNEL.isRemotePresent(event.getConnection())) {
         TellusMinimapForge.CHANNEL.sendToServer(new ForgeClientReadyMessage());
      }
   }

   private static void loggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
      TellusMinimapClientRuntime.disconnected(overlay);
   }
}
