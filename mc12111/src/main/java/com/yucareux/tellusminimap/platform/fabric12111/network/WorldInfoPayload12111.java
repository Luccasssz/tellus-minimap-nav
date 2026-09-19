package com.yucareux.tellusminimap.platform.fabric12111.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record WorldInfoPayload12111(WorldInfoData data) implements CustomPacketPayload {
   public static final Type<WorldInfoPayload12111> TYPE = new Type<>(TellusMinimap.id("world_info"));
   public static final StreamCodec<RegistryFriendlyByteBuf, WorldInfoPayload12111> CODEC = new StreamCodec<>() {
      @Override public WorldInfoPayload12111 decode(RegistryFriendlyByteBuf buffer) { return new WorldInfoPayload12111(buffer); }
      @Override public void encode(RegistryFriendlyByteBuf buffer, WorldInfoPayload12111 value) { value.write(buffer); }
   };

   public WorldInfoPayload12111(RegistryFriendlyByteBuf buffer) {
      this(new WorldInfoData(buffer.readBoolean(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readUtf(16), buffer.readBoolean()));
   }
   public WorldInfoPayload12111 { data = Objects.requireNonNullElseGet(data, WorldInfoData::inactive); }
   public static WorldInfoPayload12111 from(WorldInfoData data) { return new WorldInfoPayload12111(data); }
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
