package com.yucareux.tellusminimap.platform.fabric1211.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TeleportPayload1211(TeleportRequest request) implements CustomPacketPayload {
   public static final Type<TeleportPayload1211> TYPE = new Type<>(TellusMinimap.id("teleport"));
   public static final StreamCodec<RegistryFriendlyByteBuf, TeleportPayload1211> CODEC = new StreamCodec<>() {
      @Override public TeleportPayload1211 decode(RegistryFriendlyByteBuf buffer) { return new TeleportPayload1211(buffer); }
      @Override public void encode(RegistryFriendlyByteBuf buffer, TeleportPayload1211 value) { value.write(buffer); }
   };
   public TeleportPayload1211(RegistryFriendlyByteBuf buffer) { this(new TeleportRequest(buffer.readDouble(), buffer.readDouble())); }
   public TeleportPayload1211 { request = Objects.requireNonNull(request, "request"); }
   private void write(RegistryFriendlyByteBuf buffer) { buffer.writeDouble(request.latitude()); buffer.writeDouble(request.longitude()); }
   @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
