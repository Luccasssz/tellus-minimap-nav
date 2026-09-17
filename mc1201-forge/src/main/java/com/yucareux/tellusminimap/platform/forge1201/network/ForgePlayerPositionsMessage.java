package com.yucareux.tellusminimap.platform.forge1201.network;

import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.player.PlayerGeoQuantizer;
import com.yucareux.tellusminimap.common.player.PlayerWirePosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;

public record ForgePlayerPositionsMessage(PlayerPositionsUpdate data) {
   public ForgePlayerPositionsMessage { data = Objects.requireNonNullElseGet(data, PlayerPositionsUpdate::empty); }
   public static void encode(ForgePlayerPositionsMessage message, FriendlyByteBuf buffer) {
      PlayerPositionsUpdate data = message.data();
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
   public static ForgePlayerPositionsMessage decode(FriendlyByteBuf buffer) {
      boolean full = buffer.readBoolean();
      int count = buffer.readVarInt();
      if (count < 0 || count > PlayerPositionsUpdate.MAX_PLAYERS) throw new IllegalArgumentException("Invalid player count: " + count);
      ArrayList<PlayerWirePosition> players = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
         UUID uuid = buffer.readUUID();
         String name = buffer.readUtf(48);
         int lat = PlayerGeoQuantizer.latitudeFromWire(buffer.readVarInt());
         int lon = PlayerGeoQuantizer.longitudeFromWire(buffer.readVarInt());
         int yaw = buffer.readShort() & 0xFFFF;
         players.add(new PlayerWirePosition(uuid, name, lat, lon, yaw));
      }
      int removedCount = buffer.readVarInt();
      if (removedCount < 0 || removedCount > PlayerPositionsUpdate.MAX_REMOVED) throw new IllegalArgumentException("Invalid removed count: " + removedCount);
      ArrayList<UUID> removed = new ArrayList<>(removedCount);
      for (int i = 0; i < removedCount; i++) removed.add(buffer.readUUID());
      return new ForgePlayerPositionsMessage(new PlayerPositionsUpdate(full, List.copyOf(players), List.copyOf(removed)));
   }
}
