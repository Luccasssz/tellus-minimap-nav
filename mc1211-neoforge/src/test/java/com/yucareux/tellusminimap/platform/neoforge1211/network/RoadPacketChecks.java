package com.yucareux.tellusminimap.platform.neoforge1211.network;

import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import com.yucareux.tellusminimap.common.road.RoadTilePage;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

public final class RoadPacketChecks {
    public static void main(String[] args) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var request = new RoadRequestPayload(ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), 11L, -1, 0);
            RoadRequestPayload.CODEC.encode(buffer, request);
            if (!request.equals(RoadRequestPayload.CODEC.decode(buffer))) throw new AssertionError("request round-trip");
            var ramp = new Road("fine ramp", 123L, "motorway_link", true, false, 4.25, 2,
                List.of(new RoadPoint(-512, 62, 256), new RoadPoint(-0.001, 83.5, 512)));
            var payload = new RoadPagePayload(11L, -1, 0, new RoadTilePage(0, 1, List.of(ramp), 4));
            RoadPagePayload.CODEC.encode(buffer, payload);
            if (!payload.equals(RoadPagePayload.CODEC.decode(buffer))) throw new AssertionError("road round-trip");
            var unavailable = new RoadPagePayload(11L, -1, 0, null);
            RoadPagePayload.CODEC.encode(buffer, unavailable);
            if (!unavailable.equals(RoadPagePayload.CODEC.decode(buffer))) throw new AssertionError("miss round-trip");
            RoadPagePayload.CODEC.encode(buffer, new RoadPagePayload(11L, 5, 0, payload.page()));
            try {
                RoadPagePayload.CODEC.decode(buffer);
                throw new AssertionError("wrong tile accepted");
            } catch (IllegalArgumentException expected) {
                // The claimed tile does not contain either end of this ramp.
            }
        } finally {
            buffer.release();
        }
    }
}
