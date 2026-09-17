package com.yucareux.tellusminimap.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.TeleportRequest;
import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.FabricPacket;
import net.fabricmc.fabric.api.networking.v1.PacketType;
import net.minecraft.network.FriendlyByteBuf;

/** Fabric 1.20.1 wire wrapper for a loader-neutral teleport request. */
public record TeleportPayload(TeleportRequest request) implements FabricPacket {
    public static final PacketType<TeleportPayload> TYPE = PacketType.create(TellusMinimap.id("teleport"), TeleportPayload::new);

    public TeleportPayload(double latitude, double longitude) { this(new TeleportRequest(latitude, longitude)); }
    public TeleportPayload(FriendlyByteBuf buffer) { this(buffer.readDouble(), buffer.readDouble()); }

    public TeleportPayload {
        request = Objects.requireNonNull(request, "request");
    }

    @Override public void write(FriendlyByteBuf buffer) {
        buffer.writeDouble(request.latitude());
        buffer.writeDouble(request.longitude());
    }
    @Override public PacketType<?> getType() { return Objects.requireNonNull(TYPE, "TYPE"); }
}
