package com.yucareux.tellusminimap.platform.neoforge1211.network;

import com.yucareux.tellusminimap.TellusMinimap;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record RoadRequestPayload(ResourceLocation dimension, long token, int x, int z) implements CustomPacketPayload {
    public static final Type<RoadRequestPayload> TYPE = new Type<>(TellusMinimap.id("road_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RoadRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeResourceLocation(value.dimension);
            buf.writeLong(value.token);
            buf.writeInt(value.x);
            buf.writeInt(value.z);
        },
        buf -> new RoadRequestPayload(buf.readResourceLocation(), buf.readLong(), buf.readInt(), buf.readInt())
    );
    @Override public Type<RoadRequestPayload> type() { return TYPE; }
}
