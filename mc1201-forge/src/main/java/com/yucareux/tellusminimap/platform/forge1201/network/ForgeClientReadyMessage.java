package com.yucareux.tellusminimap.platform.forge1201.network;

import net.minecraft.network.FriendlyByteBuf;

/** Empty capability hello sent only after a Forge client has negotiated the optional channel. */
public record ForgeClientReadyMessage() {
   public static void encode(ForgeClientReadyMessage message, FriendlyByteBuf buffer) {}
   public static ForgeClientReadyMessage decode(FriendlyByteBuf buffer) { return new ForgeClientReadyMessage(); }
}
