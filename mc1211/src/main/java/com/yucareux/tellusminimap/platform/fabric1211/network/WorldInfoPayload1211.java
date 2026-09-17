package com.yucareux.tellusminimap.platform.fabric1211.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record WorldInfoPayload1211(WorldInfoData data) implements CustomPacketPayload {
   public static final Type<WorldInfoPayload1211> TYPE = new Type<>(TellusMinimap.id("world_info"));
   public static final StreamCodec<RegistryFriendlyByteBuf, WorldInfoPayload1211> CODEC = new StreamCodec<>() {
      @Override public WorldInfoPayload1211 decode(RegistryFriendlyByteBuf buffer) { return new WorldInfoPayload1211(buffer); }
      @Override public void encode(RegistryFriendlyByteBuf buffer, WorldInfoPayload1211 value) { value.write(buffer); }
   };

   public WorldInfoPayload1211(RegistryFriendlyByteBuf buffer) {
      this(new WorldInfoData(buffer.readBoolean(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readUtf(16), buffer.readBoolean()));
   }
   public WorldInfoPayload1211 { data = Objects.requireNonNullElseGet(data, WorldInfoData::inactive); }
   public static WorldInfoPayload1211 from(WorldInfoData data) { return new WorldInfoPayload1211(data); }
   private void write(RegistryFriendlyByteBuf buffer) {
      buffer.writeBoolean(data.tellusWorld());
      buffer.writeDouble(data.worldScale());
      buffer.writeDouble(data.spawnLatitude());
      buffer.writeDouble(data.spawnLongitude());
      buffer.writeDouble(data.originLatitude());
      buffer.writeDouble(data.originLongitude());
      buffer.writeUtf(data.projectionMode(), 16);
      buffer.writeBoolean(data.canTeleport());
   }
   @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
