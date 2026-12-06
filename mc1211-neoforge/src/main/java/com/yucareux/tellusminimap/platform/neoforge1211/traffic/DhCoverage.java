package com.yucareux.tellusminimap.platform.neoforge1211.traffic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import net.minecraft.client.Minecraft;

/** An expiring snapshot from the active DH renderer, never a terrain generation query. */
public final class DhCoverage {
    private static final long SAMPLE_NS = 150_000_000L, STALE_NS = 650_000_000L;
    private static Object world;
    private static long sampled;
    private static int radius;
    private static boolean failed;
    private static Access access;
    private static Set<Long> tiles = Set.of();
    private static Map<Integer, Map<Long, Visible>> levels = Map.of();

    private record Visible(Object section, DhRoadSurface buffer) {
        char[] tops() {
            try {
                if (access.enabled.getBoolean(section) && access.buffer.get(section) == buffer) {
                    return buffer.tellusMinimap$roadTops();
                }
            } catch (IllegalAccessException e) {
                if (!failed) TrafficBridge.LOG.warn("Cannot revalidate the active DH mesh", e);
                failed = true;
            }
            return null;
        }
    }

    private record Access(Field level, Method wrapper, Method minecraftLevel, Field enabled, Field buffer, Field position,
                          Method detail, Method sectionX, Method sectionZ, Field diameter) {
        static Access resolve(Class<?> tree) throws ReflectiveOperationException {
            String root = "com.seibel.distanthorizons.";
            Class<?> section = Class.forName(root + "core.render.QuadTree.LodRenderSection");
            Class<?> pos = Class.forName(root + "core.pos.DhSectionPos");
            Class<?> level = Class.forName(root + "core.level.IDhClientLevel");
            Class<?> wrapper = Class.forName(root + "core.wrapperInterfaces.world.IClientLevelWrapper");
            return new Access(Traffic075.field(tree, "level"), level.getMethod("getClientLevelWrapper"),
                wrapper.getMethod("getWrappedMcObject"), Traffic075.field(section, "renderingEnabled"),
                section.getField("renderBufferContainer"), section.getField("pos"),
                pos.getMethod("getDetailLevel", long.class), pos.getMethod("getX", long.class),
                pos.getMethod("getZ", long.class), tree.getField("blockRenderDistanceDiameter"));
        }
    }

    public static void capture(Object tree, ArrayList<?> sections) {
        if (failed || !TrafficBridge.acceptsDh()) return;
        var mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.level == null) return;
        long now = System.nanoTime();
        if (world == mc.level && now - sampled < SAMPLE_NS) return;
        try {
            if (access == null) access = Access.resolve(tree.getClass());
            Object wrapper = access.wrapper.invoke(access.level.get(tree));
            if (wrapper == null || access.minecraftLevel.invoke(wrapper) != mc.level) return;
            Map<Integer, Map<Long, Visible>> coverage = new HashMap<>();
            Set<Long> touched = new HashSet<>();
            var camera = mc.gameRenderer.getMainCamera().getPosition();
            int tx = Math.floorDiv((int)Math.floor(camera.x), 512), tz = Math.floorDiv((int)Math.floor(camera.z), 512);
            int extent = TrafficRoads.MAX_DISTANCE / 512 + 2;
            for (Object s : sections) {
                // DH's render-list pass requires an enabled section and a non-null buffer.
                // In partially generated sections each missing road column is independently suppressed.
                if (!access.enabled.getBoolean(s) || !(access.buffer.get(s) instanceof DhRoadSurface roads)) continue;
                char[] tops = roads.tellusMinimap$roadTops();
                if (tops == null || tops.length != 4096) continue;
                long pos = access.position.getLong(s);
                int shift = (byte)access.detail.invoke(null, pos);
                if (shift < 0 || shift > 30) continue;
                int x = (int)access.sectionX.invoke(null, pos), z = (int)access.sectionZ.invoke(null, pos);
                long width = 1L << shift, bx = x * width, bz = z * width;
                int x0 = Math.max(tx - extent, (int)(bx >> 9)), x1 = Math.min(tx + extent, (int)((bx + width - 1) >> 9));
                int z0 = Math.max(tz - extent, (int)(bz >> 9)), z1 = Math.min(tz + extent, (int)((bz + width - 1) >> 9));
                for (int i = x0; i <= x1; i++) for (int j = z0; j <= z1; j++) touched.add(key(i, j));
                coverage.computeIfAbsent(shift, ignored -> new HashMap<>()).put(key(x, z), new Visible(s, roads));
            }
            levels = coverage;
            tiles = touched;
            radius = Math.min(TrafficRoads.MAX_DISTANCE, access.diameter.getInt(tree) / 2);
            sampled = now;
            world = mc.level;
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
            clear();
            TrafficBridge.LOG.warn("Tellus traffic could not read the DH 3.3.4-tellus.1 render sections", e);
        }
    }

    static long key(int x, int z) { return ((long)x << 32) ^ (z & 0xffffffffL); }

    static boolean overlapsTile(int x, int z) { return tiles.contains(key(x, z)); }

    static double surface(TrafficRoads.Pose p) {
        int bx = (int)Math.floor(p.x()), bz = (int)Math.floor(p.z());
        for (var entry : levels.entrySet()) {
            int shift = entry.getKey();
            var buffer = entry.getValue().get(key(bx >> shift, bz >> shift));
            if (buffer == null) continue;
            char[] tops = buffer.tops();
            if (tops == null || tops.length != 4096) continue;
            double y = surface(tops, shift, bx, bz, Minecraft.getInstance().level.getMinBuildHeight(),
                p.maxDetail(), p.mainRoad(), p.y());
            if (Double.isFinite(y)) return y;
        }
        return Double.NaN;
    }

    static double surface(char[] tops, int sectionShift, int x, int z, int minY, int maxDetail,
                          boolean mainRoad, double expectedY) {
        int detail = sectionShift - 6; // A DH section is 64 columns wide.
        if (detail < 0 || detail > maxDetail || (detail == maxDetail && !mainRoad)) return Double.NaN;
        int cell = (((x >> detail) & 63) << 6) | ((z >> detail) & 63);
        int stored = tops[cell];
        if (stored == 0) return Double.NaN;
        int y = stored - 1 + minY;
        // A concrete roof or a gravel riverbed at another elevation is not this road.
        return Math.abs(expectedY - y) <= Math.min(12, 2 + (1 << detail)) ? y : Double.NaN;
    }

    static int radius() {
        return !failed && world == Minecraft.getInstance().level && System.nanoTime() - sampled <= STALE_NS ? radius : 0;
    }

    static void clear() { world = null; sampled = 0; radius = 0; levels = Map.of(); tiles = Set.of(); }
    private DhCoverage() {}
}
