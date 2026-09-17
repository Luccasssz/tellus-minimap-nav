package com.yucareux.tellusminimap.platform.forge1201.network;

import com.yucareux.tellusminimap.common.network.TeleportRequest;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;

public record ForgeTeleportMessage(TeleportRequest request) {
   public ForgeTeleportMessage { request = Objects.requireNonNull(request, "request"); }
   public static void encode(ForgeTeleportMessage message, FriendlyByteBuf buffer) {
      buffer.writeDouble(message.request().latitude());
      buffer.writeDouble(message.request().longitude());
   }
   public static ForgeTeleportMessage decode(FriendlyByteBuf buffer) {
      return new ForgeTeleportMessage(new TeleportRequest(buffer.readDouble(), buffer.readDouble()));
   }
}
