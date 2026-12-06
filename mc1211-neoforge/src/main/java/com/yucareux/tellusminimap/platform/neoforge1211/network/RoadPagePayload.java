package com.yucareux.tellusminimap.platform.neoforge1211.network;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import com.yucareux.tellusminimap.common.road.RoadTilePage;
import com.yucareux.tellusminimap.common.road.RoadTile;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RoadPagePayload(long token, int x, int z, RoadTilePage page) implements CustomPacketPayload {
    public static final Type<RoadPagePayload> TYPE = new Type<>(TellusMinimap.id("road_page"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RoadPagePayload> CODEC =
        StreamCodec.of((buf, payload) -> payload.write(buf), RoadPagePayload::read);

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeLong(token);
        buf.writeInt(x);
        buf.writeInt(z);
        buf.writeBoolean(page != null);
        if (page == null) return;
        buf.writeByte(page.maxDhRoadDetail());
        buf.writeVarInt(page.index());
        buf.writeVarInt(page.count());
        buf.writeVarInt(page.roads().size());
        for (Road road : page.roads()) {
            buf.writeUtf(road.id(), RoadTilePage.MAX_ID);
            buf.writeLong(road.wayId());
            buf.writeUtf(road.highway(), RoadTilePage.MAX_HIGHWAY);
            buf.writeBoolean(road.bridge());
            buf.writeBoolean(road.tunnel());
            buf.writeDouble(road.width());
            buf.writeVarInt(road.lanes());
            buf.writeVarInt(road.points().size());
            for (RoadPoint p : road.points()) {
                buf.writeDouble(p.x());
                buf.writeDouble(p.y());
                buf.writeDouble(p.z());
            }
        }
    }

    private static RoadPagePayload read(RegistryFriendlyByteBuf buf) {
        long token = buf.readLong();
        int x = buf.readInt(), z = buf.readInt();
        if (!buf.readBoolean()) return new RoadPagePayload(token, x, z, null);
        int maxDetail = bounded(buf.readByte(), -1, 24);
        int index = buf.readVarInt();
        int count = bounded(buf.readVarInt(), 1, RoadTilePage.MAX_PAGES);
        bounded(index, 0, count - 1);
        int roads = bounded(buf.readVarInt(), 0, RoadTilePage.MAX_PAGE_ROADS);
        int remaining = RoadTilePage.MAX_PAGE_POINTS;
        List<Road> decoded = new ArrayList<>(roads);
        for (int i = 0; i < roads; i++) {
            String id = buf.readUtf(RoadTilePage.MAX_ID);
            long way = buf.readLong();
            String highway = buf.readUtf(RoadTilePage.MAX_HIGHWAY);
            boolean bridge = buf.readBoolean(), tunnel = buf.readBoolean();
            double width = buf.readDouble();
            int lanes = buf.readVarInt();
            int size = bounded(buf.readVarInt(), 2, remaining);
            remaining -= size;
            List<RoadPoint> points = new ArrayList<>(size);
            double minX = (double)x * RoadTile.SIZE, minZ = (double)z * RoadTile.SIZE;
            for (int j = 0; j < size; j++) {
                RoadPoint point = new RoadPoint(buf.readDouble(), buf.readDouble(), buf.readDouble());
                if (point.x() < minX - 0.001 || point.x() > minX + RoadTile.SIZE + 0.001
                        || point.z() < minZ - 0.001 || point.z() > minZ + RoadTile.SIZE + 0.001
                        || Math.abs(point.y()) > 32_768) throw new IllegalArgumentException("Point outside road tile");
                points.add(point);
            }
            decoded.add(new Road(id, way, highway, bridge, tunnel, width, lanes, points));
        }
        return new RoadPagePayload(token, x, z, new RoadTilePage(index, count, decoded, maxDetail));
    }

    private static int bounded(int value, int min, int max) {
        if (value < min || value > max) throw new IllegalArgumentException("Invalid road page size or index");
        return value;
    }
    @Override public Type<RoadPagePayload> type() { return TYPE; }
}
