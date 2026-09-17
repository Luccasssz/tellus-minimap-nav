package com.yucareux.tellusminimap.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.FabricPacket;
import net.fabricmc.fabric.api.networking.v1.PacketType;
import net.minecraft.network.FriendlyByteBuf;

/** Fabric 1.20.1 wire wrapper for loader-neutral WorldInfoData. */
public record WorldInfoPayload(WorldInfoData data) implements FabricPacket {
    public static final PacketType<WorldInfoPayload> TYPE = PacketType.create(TellusMinimap.id("world_info"), WorldInfoPayload::new);

    public WorldInfoPayload(FriendlyByteBuf buffer) {
        this(new WorldInfoData(
            buffer.readBoolean(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readUtf(16), buffer.readBoolean()
        ));
    }

    public WorldInfoPayload {
        data = Objects.requireNonNullElseGet(data, WorldInfoData::inactive);
    }

    public static WorldInfoPayload from(WorldInfoData data) { return new WorldInfoPayload(data); }
    public static WorldInfoPayload inactive() { return from(WorldInfoData.inactive()); }

    @Override
    public void write(FriendlyByteBuf buffer) {
        buffer.writeBoolean(data.tellusWorld());
        buffer.writeDouble(data.worldScale());
        buffer.writeDouble(data.spawnLatitude());
        buffer.writeDouble(data.spawnLongitude());
        buffer.writeDouble(data.originLatitude());
        buffer.writeDouble(data.originLongitude());
        buffer.writeUtf(data.projectionMode(), 16);
        buffer.writeBoolean(data.canTeleport());
    }

    @Override public PacketType<?> getType() { return Objects.requireNonNull(TYPE, "TYPE"); }
}
