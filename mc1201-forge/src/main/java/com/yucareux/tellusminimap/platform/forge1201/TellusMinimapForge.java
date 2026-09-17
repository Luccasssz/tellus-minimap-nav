package com.yucareux.tellusminimap.platform.forge1201;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.ClientInboundBridge;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import com.yucareux.tellusminimap.network.ServerNetworkBridge;
import com.yucareux.tellusminimap.platform.forge1201.network.ForgeClientReadyMessage;
import com.yucareux.tellusminimap.platform.forge1201.network.ForgePlayerPositionsMessage;
import com.yucareux.tellusminimap.platform.forge1201.network.ForgeTeleportMessage;
import com.yucareux.tellusminimap.platform.forge1201.network.ForgeWorldInfoMessage;
import com.yucareux.tellusminimap.server.TellusMinimapServerRuntime;
import com.yucareux.tellusminimap.server.command.RadarPrivacyCommand;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Forge 1.20.1 adapter. */
@Mod(TellusMinimap.MOD_ID)
public final class TellusMinimapForge {
   private static final String PROTOCOL = "3";
   private static final Set<UUID> CAPABLE_CLIENTS = ConcurrentHashMap.newKeySet();
   public static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
      .named(TellusMinimap.id("main"))
      .networkProtocolVersion(() -> PROTOCOL)
      .clientAcceptedVersions(TellusMinimapForge::acceptsRemoteProtocol)
      .serverAcceptedVersions(TellusMinimapForge::acceptsRemoteProtocol)
      .simpleChannel();

   public TellusMinimapForge(FMLJavaModLoadingContext loadingContext) {
      RuntimePaths.configure(FMLPaths.GAMEDIR.get(), FMLPaths.CONFIGDIR.get());
      TellusMinimapServerRuntime.configure(RuntimePaths.configDir());
      registerNetwork();

      ServerNetworkBridge.install(new ServerNetworkBridge.Transport() {
         @Override public boolean canSendWorldInfo(ServerPlayer player) { return canSendTo(player); }
         @Override public void sendWorldInfo(ServerPlayer player, WorldInfoData data) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new ForgeWorldInfoMessage(data));
         }
         @Override public boolean canSendPlayerPositions(ServerPlayer player) { return canSendTo(player); }
         @Override public void sendPlayerPositions(ServerPlayer player, PlayerPositionsUpdate update) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new ForgePlayerPositionsMessage(update));
         }
      });

      MinecraftForge.EVENT_BUS.addListener(this::onRegisterCommands);
      MinecraftForge.EVENT_BUS.addListener(this::onServerStarted);
      MinecraftForge.EVENT_BUS.addListener(this::onServerStopping);
      MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
      MinecraftForge.EVENT_BUS.addListener(this::onLogin);
      MinecraftForge.EVENT_BUS.addListener(this::onLogout);
      MinecraftForge.EVENT_BUS.addListener(this::onChangedDimension);
      MinecraftForge.EVENT_BUS.addListener(this::onRespawn);

      IEventBus modBus = loadingContext.getModEventBus();
      DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> TellusMinimapForgeClient.register(modBus));
      TellusMinimap.LOGGER.info("Tellus Minimap initialized on Minecraft 1.20.1 Forge.");
   }

   private static boolean acceptsRemoteProtocol(String remoteVersion) {
      return PROTOCOL.equals(remoteVersion)
         || NetworkRegistry.ABSENT.equals(remoteVersion)
         || NetworkRegistry.ACCEPTVANILLA.equals(remoteVersion);
   }

   static boolean canSendTo(ServerPlayer player) {
      return player != null && CAPABLE_CLIENTS.contains(player.getUUID());
   }

   private static void registerNetwork() {
      int id = 0;
      CHANNEL.registerMessage(id++, ForgeWorldInfoMessage.class, ForgeWorldInfoMessage::encode, ForgeWorldInfoMessage::decode,
         TellusMinimapForge::handleWorldInfo, java.util.Optional.of(NetworkDirection.PLAY_TO_CLIENT));
      CHANNEL.registerMessage(id++, ForgePlayerPositionsMessage.class, ForgePlayerPositionsMessage::encode, ForgePlayerPositionsMessage::decode,
         TellusMinimapForge::handlePlayerPositions, java.util.Optional.of(NetworkDirection.PLAY_TO_CLIENT));
      CHANNEL.registerMessage(id++, ForgeClientReadyMessage.class, ForgeClientReadyMessage::encode, ForgeClientReadyMessage::decode,
         TellusMinimapForge::handleClientReady, java.util.Optional.of(NetworkDirection.PLAY_TO_SERVER));
      CHANNEL.registerMessage(id, ForgeTeleportMessage.class, ForgeTeleportMessage::encode, ForgeTeleportMessage::decode,
         TellusMinimapForge::handleTeleport, java.util.Optional.of(NetworkDirection.PLAY_TO_SERVER));
   }

   private static void handleWorldInfo(ForgeWorldInfoMessage message, Supplier<NetworkEvent.Context> contextSupplier) {
      NetworkEvent.Context context = contextSupplier.get();
      context.enqueueWork(() -> ClientInboundBridge.worldInfo(message.data()));
      context.setPacketHandled(true);
   }

   private static void handlePlayerPositions(ForgePlayerPositionsMessage message, Supplier<NetworkEvent.Context> contextSupplier) {
      NetworkEvent.Context context = contextSupplier.get();
      context.enqueueWork(() -> ClientInboundBridge.playerPositions(message.data()));
      context.setPacketHandled(true);
   }

   private static void handleClientReady(ForgeClientReadyMessage message, Supplier<NetworkEvent.Context> contextSupplier) {
      NetworkEvent.Context context = contextSupplier.get();
      ServerPlayer sender = context.getSender();
      context.enqueueWork(() -> {
         if (sender == null) return;
         CAPABLE_CLIENTS.add(sender.getUUID());
         TellusMinimapServerRuntime.playerJoined(sender);
      });
      context.setPacketHandled(true);
   }

   private static void handleTeleport(ForgeTeleportMessage message, Supplier<NetworkEvent.Context> contextSupplier) {
      NetworkEvent.Context context = contextSupplier.get();
      ServerPlayer sender = context.getSender();
      context.enqueueWork(() -> TellusMinimapServerRuntime.handleTeleport(sender, message.request()));
      context.setPacketHandled(true);
   }

   private void onRegisterCommands(RegisterCommandsEvent event) { RadarPrivacyCommand.register(event.getDispatcher()); }
   private void onServerStarted(ServerStartedEvent event) { CAPABLE_CLIENTS.clear(); TellusMinimapServerRuntime.serverStarted(); }
   private void onServerStopping(ServerStoppingEvent event) { CAPABLE_CLIENTS.clear(); TellusMinimapServerRuntime.serverStopping(); }
   private void onServerTick(TickEvent.ServerTickEvent event) {
      if (event.phase == TickEvent.Phase.END) TellusMinimapServerRuntime.endServerTick(event.getServer());
   }
   private void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
      if (event.getEntity() instanceof ServerPlayer player) {
         CAPABLE_CLIENTS.remove(player.getUUID());
         TellusMinimapServerRuntime.playerJoined(player);
      }
   }
   private void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
      if (event.getEntity() instanceof ServerPlayer player) {
         CAPABLE_CLIENTS.remove(player.getUUID());
         TellusMinimapServerRuntime.playerDisconnected(player);
      }
   }
   private void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
      if (event.getEntity() instanceof ServerPlayer player) TellusMinimapServerRuntime.playerWorldChanged(player);
   }
   private void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
      if (event.getEntity() instanceof ServerPlayer player) TellusMinimapServerRuntime.playerRespawned(player);
   }
}
