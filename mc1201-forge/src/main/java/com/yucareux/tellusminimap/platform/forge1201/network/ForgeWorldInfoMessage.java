package com.yucareux.tellusminimap.platform.forge1201.network;

import com.yucareux.tellusminimap.common.network.WorldInfoData;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;

public record ForgeWorldInfoMessage(WorldInfoData data) {
   public ForgeWorldInfoMessage { data = Objects.requireNonNullElseGet(data, WorldInfoData::inactive); }
   public static void encode(ForgeWorldInfoMessage message, FriendlyByteBuf buffer) {
      WorldInfoData data = message.data();
      buffer.writeBoolean(data.tellusWorld());
      buffer.writeDouble(data.worldScale());
      buffer.writeDouble(data.spawnLatitude());
      buffer.writeDouble(data.spawnLongitude());
      buffer.writeDouble(data.originLatitude());
      buffer.writeDouble(data.originLongitude());
      buffer.writeUtf(data.projectionMode(), 16);
      buffer.writeBoolean(data.canTeleport());
   }
   public static ForgeWorldInfoMessage decode(FriendlyByteBuf buffer) {
      return new ForgeWorldInfoMessage(new WorldInfoData(
         buffer.readBoolean(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readUtf(16), buffer.readBoolean()
      ));
   }
}
