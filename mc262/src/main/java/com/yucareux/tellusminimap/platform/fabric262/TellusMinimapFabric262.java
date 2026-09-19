package com.yucareux.tellusminimap.platform.fabric262;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import com.yucareux.tellusminimap.network.ServerNetworkBridge;
import com.yucareux.tellusminimap.platform.fabric262.network.PlayerPositionsPayload262;
import com.yucareux.tellusminimap.platform.fabric262.network.TeleportPayload262;
import com.yucareux.tellusminimap.platform.fabric262.network.WorldInfoPayload262;
import com.yucareux.tellusminimap.server.TellusMinimapServerRuntime;
import com.yucareux.tellusminimap.server.command.RadarPrivacyCommand;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;

/** Fabric 26.2 adapter using the typed CustomPacketPayload API. */
public final class TellusMinimapFabric262 implements ModInitializer {
   @Override public void onInitialize() {
      FabricLoader loader = FabricLoader.getInstance();
      RuntimePaths.configure(loader.getGameDir(), loader.getConfigDir());
      TellusMinimapServerRuntime.configure(RuntimePaths.configDir());

      PayloadTypeRegistry.clientboundPlay().register(WorldInfoPayload262.TYPE, WorldInfoPayload262.CODEC);
      PayloadTypeRegistry.clientboundPlay().register(PlayerPositionsPayload262.TYPE, PlayerPositionsPayload262.CODEC);
      PayloadTypeRegistry.serverboundPlay().register(TeleportPayload262.TYPE, TeleportPayload262.CODEC);

      ServerNetworkBridge.install(new ServerNetworkBridge.Transport() {
         @Override public boolean canSendWorldInfo(ServerPlayer player) { return ServerPlayNetworking.canSend(player, WorldInfoPayload262.TYPE); }
         @Override public void sendWorldInfo(ServerPlayer player, WorldInfoData data) { ServerPlayNetworking.send(player, WorldInfoPayload262.from(data)); }
         @Override public boolean canSendPlayerPositions(ServerPlayer player) { return ServerPlayNetworking.canSend(player, PlayerPositionsPayload262.TYPE); }
         @Override public void sendPlayerPositions(ServerPlayer player, PlayerPositionsUpdate update) { ServerPlayNetworking.send(player, PlayerPositionsPayload262.from(update)); }
      });

      ServerPlayNetworking.registerGlobalReceiver(TeleportPayload262.TYPE, (payload, context) ->
         TellusMinimapServerRuntime.handleTeleport(context.player(), payload.request())
      );
      CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> RadarPrivacyCommand.register(dispatcher));
      ServerLifecycleEvents.SERVER_STARTED.register(server -> TellusMinimapServerRuntime.serverStarted());
      ServerLifecycleEvents.SERVER_STOPPING.register(server -> TellusMinimapServerRuntime.serverStopping());
      ServerTickEvents.END_SERVER_TICK.register(TellusMinimapServerRuntime::endServerTick);
      ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> TellusMinimapServerRuntime.playerJoined(handler.getPlayer()));
      ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> TellusMinimapServerRuntime.playerDisconnected(handler.getPlayer()));
      ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> TellusMinimapServerRuntime.playerWorldChanged(player));
      ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> TellusMinimapServerRuntime.playerRespawned(newPlayer));
      TellusMinimap.LOGGER.info("Tellus Minimap initialized on Minecraft 26.2 Fabric.");
   }
}
