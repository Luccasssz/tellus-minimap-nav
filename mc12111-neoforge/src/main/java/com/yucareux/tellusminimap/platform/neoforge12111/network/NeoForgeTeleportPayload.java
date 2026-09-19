package com.yucareux.tellusminimap.platform.neoforge12111.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NeoForgeTeleportPayload(TeleportRequest request) implements CustomPacketPayload {
    public static final Type<NeoForgeTeleportPayload> TYPE = new Type<>(TellusMinimap.id("teleport"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NeoForgeTeleportPayload> CODEC = new StreamCodec<>() {
        @Override public NeoForgeTeleportPayload decode(RegistryFriendlyByteBuf buffer) { return new NeoForgeTeleportPayload(buffer); }
        @Override public void encode(RegistryFriendlyByteBuf buffer, NeoForgeTeleportPayload value) { value.write(buffer); }
    };
    public NeoForgeTeleportPayload(RegistryFriendlyByteBuf buffer) { this(new TeleportRequest(buffer.readDouble(), buffer.readDouble())); }
    public NeoForgeTeleportPayload { request = Objects.requireNonNull(request, "request"); }
    private void write(RegistryFriendlyByteBuf buffer) { buffer.writeDouble(request.latitude()); buffer.writeDouble(request.longitude()); }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
