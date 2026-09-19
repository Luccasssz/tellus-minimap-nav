package com.yucareux.tellusminimap.platform.fabric262.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TeleportPayload262(TeleportRequest request) implements CustomPacketPayload {
   public static final Type<TeleportPayload262> TYPE = new Type<>(TellusMinimap.id("teleport"));
   public static final StreamCodec<RegistryFriendlyByteBuf, TeleportPayload262> CODEC = new StreamCodec<>() {
      @Override public TeleportPayload262 decode(RegistryFriendlyByteBuf buffer) { return new TeleportPayload262(buffer); }
      @Override public void encode(RegistryFriendlyByteBuf buffer, TeleportPayload262 value) { value.write(buffer); }
   };
   public TeleportPayload262(RegistryFriendlyByteBuf buffer) { this(new TeleportRequest(buffer.readDouble(), buffer.readDouble())); }
   public TeleportPayload262 { request = Objects.requireNonNull(request, "request"); }
   private void write(RegistryFriendlyByteBuf buffer) { buffer.writeDouble(request.latitude()); buffer.writeDouble(request.longitude()); }
   @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
