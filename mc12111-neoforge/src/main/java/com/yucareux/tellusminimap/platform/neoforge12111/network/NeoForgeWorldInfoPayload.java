package com.yucareux.tellusminimap.platform.neoforge12111.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NeoForgeWorldInfoPayload(WorldInfoData data) implements CustomPacketPayload {
    public static final Type<NeoForgeWorldInfoPayload> TYPE = new Type<>(TellusMinimap.id("world_info"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NeoForgeWorldInfoPayload> CODEC = new StreamCodec<>() {
        @Override public NeoForgeWorldInfoPayload decode(RegistryFriendlyByteBuf buffer) { return new NeoForgeWorldInfoPayload(buffer); }
        @Override public void encode(RegistryFriendlyByteBuf buffer, NeoForgeWorldInfoPayload value) { value.write(buffer); }
    };

    public NeoForgeWorldInfoPayload(RegistryFriendlyByteBuf buffer) {
        this(new WorldInfoData(buffer.readBoolean(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readUtf(16), buffer.readBoolean()));
    }
    public NeoForgeWorldInfoPayload { data = Objects.requireNonNullElseGet(data, WorldInfoData::inactive); }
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
