package com.yucareux.tellusminimap.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.player.PlayerGeoQuantizer;
import com.yucareux.tellusminimap.common.player.PlayerWirePosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.FabricPacket;
import net.fabricmc.fabric.api.networking.v1.PacketType;
import net.minecraft.network.FriendlyByteBuf;

/** Fabric 1.20.1 wire wrapper for loader-neutral player snapshot/delta data. */
public record PlayerPositionsPayload(PlayerPositionsUpdate data) implements FabricPacket {
   public static final PacketType<PlayerPositionsPayload> TYPE = PacketType.create(TellusMinimap.id("player_positions"), PlayerPositionsPayload::new);

   public PlayerPositionsPayload(FriendlyByteBuf buffer) {
      this(new PlayerPositionsUpdate(buffer.readBoolean(), readPlayers(buffer), readRemoved(buffer)));
   }

   public PlayerPositionsPayload {
      data = Objects.requireNonNullElseGet(data, PlayerPositionsUpdate::empty);
   }

   public static PlayerPositionsPayload from(PlayerPositionsUpdate update) { return new PlayerPositionsPayload(update); }
   public static PlayerPositionsPayload full(List<PlayerWirePosition> players) { return from(PlayerPositionsUpdate.full(players)); }
   public static PlayerPositionsPayload delta(List<PlayerWirePosition> players, List<UUID> removed) { return from(PlayerPositionsUpdate.delta(players, removed)); }
   public static PlayerPositionsPayload empty() { return from(PlayerPositionsUpdate.empty()); }

   @Override
   public void write(FriendlyByteBuf buffer) {
      buffer.writeBoolean(data.full());
      buffer.writeVarInt(data.players().size());
      for (PlayerWirePosition player : data.players()) {
         buffer.writeUUID(player.uuid());
         buffer.writeUtf(player.name(), 48);
         buffer.writeVarInt(PlayerGeoQuantizer.latitudeToWire(player.latitudeQ()));
         buffer.writeVarInt(PlayerGeoQuantizer.longitudeToWire(player.longitudeQ()));
         buffer.writeShort(player.yawQ() & 0xFFFF);
      }
      buffer.writeVarInt(data.removed().size());
      for (UUID uuid : data.removed()) buffer.writeUUID(uuid);
   }

   @Override public PacketType<?> getType() { return Objects.requireNonNull(TYPE, "TYPE"); }

   private static List<PlayerWirePosition> readPlayers(FriendlyByteBuf buffer) {
      int count = buffer.readVarInt();
      if (count < 0 || count > PlayerPositionsUpdate.MAX_PLAYERS) throw new IllegalArgumentException("Invalid player position count: " + count);
      ArrayList<PlayerWirePosition> result = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
         UUID uuid = buffer.readUUID();
         String name = buffer.readUtf(48);
         int latitude = PlayerGeoQuantizer.latitudeFromWire(buffer.readVarInt());
         int longitude = PlayerGeoQuantizer.longitudeFromWire(buffer.readVarInt());
         int yaw = buffer.readShort() & 0xFFFF;
         result.add(new PlayerWirePosition(uuid, name, latitude, longitude, yaw));
      }
      return List.copyOf(result);
   }

   private static List<UUID> readRemoved(FriendlyByteBuf buffer) {
      int count = buffer.readVarInt();
      if (count < 0 || count > PlayerPositionsUpdate.MAX_REMOVED) throw new IllegalArgumentException("Invalid removed player count: " + count);
      ArrayList<UUID> result = new ArrayList<>(count);
      for (int i = 0; i < count; i++) result.add(buffer.readUUID());
      return List.copyOf(result);
   }
}
