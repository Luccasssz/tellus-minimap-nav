package com.yucareux.tellusminimap.platform.fabric12111.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TeleportPayload12111(TeleportRequest request) implements CustomPacketPayload {
   public static final Type<TeleportPayload12111> TYPE = new Type<>(TellusMinimap.id("teleport"));
   public static final StreamCodec<RegistryFriendlyByteBuf, TeleportPayload12111> CODEC = new StreamCodec<>() {
      @Override public TeleportPayload12111 decode(RegistryFriendlyByteBuf buffer) { return new TeleportPayload12111(buffer); }
      @Override public void encode(RegistryFriendlyByteBuf buffer, TeleportPayload12111 value) { value.write(buffer); }
   };
   public TeleportPayload12111(RegistryFriendlyByteBuf buffer) { this(new TeleportRequest(buffer.readDouble(), buffer.readDouble())); }
   public TeleportPayload12111 { request = Objects.requireNonNull(request, "request"); }
   private void write(RegistryFriendlyByteBuf buffer) { buffer.writeDouble(request.latitude()); buffer.writeDouble(request.longitude()); }
   @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
