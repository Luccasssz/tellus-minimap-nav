package com.yucareux.tellusminimap.platform.neoforge1211.traffic;

import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Surface captured from the very full-data columns DH converts to the section mesh.
 * Zero means missing, covered or a different material. Other heights are relative to the level minimum + 1. */
public interface DhRoadSurface {
    char[] tellusMinimap$roadTops();
    void tellusMinimap$installTops(char[] tops);

    final class Reader {
        private static final char[] EMPTY = new char[0];
        private static volatile Reader reader;
        private static volatile boolean failed;
        private final Field columns, palette;
        private final Method size, block, isAir, unwrap;
        private final MethodHandle id, bottom, height;

        private Reader() throws ReflectiveOperationException {
            String root = "com.seibel.distanthorizons.";
            Class<?> source = Class.forName(root + "core.dataObjects.fullData.sources.FullDataSourceV2");
            columns = source.getField("dataPoints");
            palette = source.getField("mapping");
            size = palette.getType().getMethod("size");
            block = palette.getType().getMethod("getBlockStateWrapper", int.class);
            isAir = block.getReturnType().getMethod("isAir");
            unwrap = block.getReturnType().getMethod("getWrappedMcObject");
            Class<?> util = Class.forName(root + "core.util.FullDataPointUtil");
            var lookup = MethodHandles.publicLookup();
            id = lookup.unreflect(util.getMethod("getId", long.class));
            bottom = lookup.unreflect(util.getMethod("getBottomY", long.class));
            height = lookup.unreflect(util.getMethod("getHeight", long.class));
        }

        public static char[] capture(Object source) {
            if (source == null || failed || !ClientGeoState.isTellusWorld() || !TrafficBridge.supportsRoadColumns()) return EMPTY;
            try {
                Reader access = reader;
                if (access == null) reader = access = new Reader();
                return access.read(source);
            } catch (Throwable e) {
                if (e instanceof VirtualMachineError fatal) throw fatal;
                if (!failed) TrafficBridge.LOG.warn("Cannot read the Tellus road material in DH render data", e);
                failed = true;
                return EMPTY;
            }
        }

        private char[] read(Object source) throws Throwable {
            Object mapping = palette.get(source);
            int count = (int)size.invoke(mapping);
            byte[] materials = new byte[count]; // 0 opaque/other, 1 air, 2 Tellus road material
            boolean hasRoadMaterial = false;
            for (int i = 0; i < count; i++) {
                Object wrapper = block.invoke(mapping, i);
                // DH's AIR singleton has no wrapped Minecraft block state.
                if ((boolean)isAir.invoke(wrapper)) { materials[i] = 1; continue; }
                Object wrapped = unwrap.invoke(wrapper);
                if (!(wrapped instanceof BlockState state)) continue;
                if (state.is(Blocks.GRAY_CONCRETE) || state.is(Blocks.WHITE_CONCRETE)
                        || state.is(Blocks.SMOOTH_STONE) || state.is(Blocks.GRAVEL) || state.is(Blocks.DIRT_PATH)) {
                    materials[i] = 2;
                    hasRoadMaterial = true;
                }
            }
            if (!hasRoadMaterial) return EMPTY;
            var points = (LongArrayList[])columns.get(source);
            char[] result = EMPTY;
            for (int cell = 0; cell < points.length; cell++) {
                LongArrayList column = points[cell];
                if (column == null) continue;
                for (int i = 0; i < column.size(); i++) {
                    long p = column.getLong(i);
                    int material = materials[(int)id.invokeExact(p)];
                    if (material == 1) continue;
                    if (material == 2) {
                        int y = (int)bottom.invokeExact(p) + (int)height.invokeExact(p) + 1;
                        if (result == EMPTY) result = new char[points.length];
                        result[cell] = (char)y;
                    }
                    break;
                }
            }
            return result;
        }
    }
}
