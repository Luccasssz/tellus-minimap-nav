package com.yucareux.tellusminimap.network;

import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import java.util.Objects;
import net.minecraft.server.level.ServerPlayer;

/** Minecraft-facing, loader-neutral server transport installed by Fabric/Forge/NeoForge adapters. */
public final class ServerNetworkBridge {
   public interface Transport {
      boolean canSendWorldInfo(ServerPlayer player);
      void sendWorldInfo(ServerPlayer player, WorldInfoData data);
      boolean canSendPlayerPositions(ServerPlayer player);
      void sendPlayerPositions(ServerPlayer player, PlayerPositionsUpdate update);
   }

   private static final Transport NOOP = new Transport() {
      @Override public boolean canSendWorldInfo(ServerPlayer player) { return false; }
      @Override public void sendWorldInfo(ServerPlayer player, WorldInfoData data) {}
      @Override public boolean canSendPlayerPositions(ServerPlayer player) { return false; }
      @Override public void sendPlayerPositions(ServerPlayer player, PlayerPositionsUpdate update) {}
   };
   private static volatile Transport transport = NOOP;

   private ServerNetworkBridge() {}

   public static void install(Transport value) { transport = Objects.requireNonNullElse(value, NOOP); }
   public static void reset() { transport = NOOP; }
   public static boolean canSendWorldInfo(ServerPlayer player) { return transport.canSendWorldInfo(player); }
   public static void sendWorldInfo(ServerPlayer player, WorldInfoData data) { transport.sendWorldInfo(player, data); }
   public static boolean canSendPlayerPositions(ServerPlayer player) { return transport.canSendPlayerPositions(player); }
   public static void sendPlayerPositions(ServerPlayer player, PlayerPositionsUpdate update) { transport.sendPlayerPositions(player, update); }
}
