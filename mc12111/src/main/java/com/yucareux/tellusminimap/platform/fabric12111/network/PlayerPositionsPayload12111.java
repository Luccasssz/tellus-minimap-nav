package com.yucareux.tellusminimap.platform.fabric12111.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.player.PlayerGeoQuantizer;
import com.yucareux.tellusminimap.common.player.PlayerWirePosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PlayerPositionsPayload12111(PlayerPositionsUpdate data) implements CustomPacketPayload {
   public static final Type<PlayerPositionsPayload12111> TYPE = new Type<>(TellusMinimap.id("player_positions"));
   public static final StreamCodec<RegistryFriendlyByteBuf, PlayerPositionsPayload12111> CODEC = new StreamCodec<>() {
      @Override public PlayerPositionsPayload12111 decode(RegistryFriendlyByteBuf buffer) { return new PlayerPositionsPayload12111(buffer); }
      @Override public void encode(RegistryFriendlyByteBuf buffer, PlayerPositionsPayload12111 value) { value.write(buffer); }
   };

   public PlayerPositionsPayload12111(RegistryFriendlyByteBuf buffer) {
      this(new PlayerPositionsUpdate(buffer.readBoolean(), readPlayers(buffer), readRemoved(buffer)));
   }
   public PlayerPositionsPayload12111 { data = Objects.requireNonNullElseGet(data, PlayerPositionsUpdate::empty); }
   public static PlayerPositionsPayload12111 from(PlayerPositionsUpdate update) { return new PlayerPositionsPayload12111(update); }

   private void write(RegistryFriendlyByteBuf buffer) {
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

   private static List<PlayerWirePosition> readPlayers(RegistryFriendlyByteBuf buffer) {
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

   private static List<UUID> readRemoved(RegistryFriendlyByteBuf buffer) {
      int count = buffer.readVarInt();
      if (count < 0 || count > PlayerPositionsUpdate.MAX_REMOVED) throw new IllegalArgumentException("Invalid removed player count: " + count);
      ArrayList<UUID> result = new ArrayList<>(count);
      for (int i = 0; i < count; i++) result.add(buffer.readUUID());
      return List.copyOf(result);
   }
   @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
