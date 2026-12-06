package com.yucareux.tellusminimap.platform.neoforge1211.road;

import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadTile;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Optional Tellus NeoForge 1.21.1 adapter. Bind public 0.8.4 APIs once for this world. */
public final class TellusRoadSource {
    private static final String WORLDGEN = "com.yucareux.tellus.worldgen.";
    private static final String OSM = "com.yucareux.tellus.world.data.osm.";
    private static final System.Logger LOG = System.getLogger("tellus_minimap.roads");
    private final Object generator, blocking, nonBlocking;
    private final Method osmRoads, available;
    private final boolean generatesRoads;
    private final Method fetch, features, hadMisses, waterColumn, terrainHeight, waterHeight, hasWater;
    private final Method projectX, projectZ, wayId, highway, mode, level, lanes, roadClass, baseWidth;
    private final Method effectiveWidth, longitudes, latitudes;
    private final double scale;
    private final int minY, maxY, maxDhRoadDetail;

    public static Optional<TellusRoadSource> forGenerator(Object generator) {
        if (generator == null || !generator.getClass().getName().equals(WORLDGEN + "EarthChunkGenerator")) {
            return Optional.empty();
        }
        try {
            return Optional.of(new TellusRoadSource(generator));
        } catch (ReflectiveOperationException | LinkageError error) {
            LOG.log(System.Logger.Level.WARNING, "Could not bind the Tellus road source", error);
            return Optional.empty();
        }
    }

    private TellusRoadSource(Object generator) throws ReflectiveOperationException {
        this.generator = generator;
        Class<?> type = generator.getClass();
        ClassLoader loader = type.getClassLoader();
        Class<?> query = Class.forName(OSM + "OsmQueryMode", false, loader);
        blocking = query.getField("BLOCKING").get(null);
        nonBlocking = query.getField("NON_BLOCKING").get(null);
        osmRoads = Class.forName(WORLDGEN + "TellusWorldgenSources", false, loader).getMethod("osmRoads");
        available = osmRoads.getReturnType().getMethod("available");
        fetch = type.getMethod("fetchOsmRoadsForAreaDetailed", int.class, int.class, int.class, int.class, int.class, query);
        features = fetch.getReturnType().getMethod("features");
        hadMisses = fetch.getReturnType().getMethod("hadCacheMisses");
        Method settings = type.getMethod("settings");
        Object worldSettings = settings.invoke(generator);
        scale = (double)settings.getReturnType().getMethod("worldScale").invoke(worldSettings);
        generatesRoads = (boolean)settings.getReturnType().getMethod("enableRoads").invoke(worldSettings)
            && scale > 0 && scale <= 15; // Matches EarthChunkGenerator.OSM_ROAD_MAX_SCALE.
        boolean dhOsm = (boolean)settings.getReturnType().getMethod("distantHorizonsOsmFeatures").invoke(worldSettings);
        int dhRoadDetail = (int)settings.getReturnType().getMethod("distantHorizonsOsmRoadMaxDetail").invoke(worldSettings);
        maxDhRoadDetail = generatesRoads && dhOsm ? maxDhDetail(scale, dhRoadDetail,
            intProperty("tellus.dhRoadMaxCellMeters", 128, 1 << 20)) : -1;
        minY = (int)type.getMethod("getMinY").invoke(generator);
        maxY = minY + (int)type.getMethod("getGenDepth").invoke(generator) - 1;

        waterColumn = type.getMethod("resolveLodWaterColumn", int.class, int.class);
        Class<?> column = waterColumn.getReturnType();
        terrainHeight = column.getMethod("terrainSurface");
        waterHeight = column.getMethod("waterSurface");
        hasWater = column.getMethod("hasWater");
        Class<?> projection = Class.forName(WORLDGEN + "EarthProjection", false, loader);
        projectX = projection.getMethod("longitudeToBlockX", double.class, double.class);
        projectZ = projection.getMethod("latToBlockZ", double.class, double.class);

        Class<?> feature = Class.forName(OSM + "RoadFeature", false, loader);
        wayId = feature.getMethod("wayId");
        highway = feature.getMethod("highwayTag");
        mode = feature.getMethod("mode");
        level = feature.getMethod("bridgeLevel");
        lanes = feature.getMethod("lanes");
        longitudes = feature.getMethod("longitudes");
        latitudes = feature.getMethod("latitudes");
        roadClass = feature.getMethod("roadClass");
        baseWidth = roadClass.getReturnType().getMethod("baseWidth");
        effectiveWidth = Class.forName(OSM + "RoadSurfaceStyle", false, loader)
            .getMethod("effectiveRoadWidth", feature, int.class, double.class);
    }

    /** Called by a road tile worker; this may load Tellus' underlying Overture tiles. */
    public RoadTile load(int tileX, int tileZ) throws Exception {
        int minX = Math.multiplyExact(tileX, RoadTile.SIZE), minZ = Math.multiplyExact(tileZ, RoadTile.SIZE);
        int maxX = Math.addExact(minX, RoadTile.SIZE), maxZ = Math.addExact(minZ, RoadTile.SIZE);
        if (!generatesRoads) return new RoadTile(tileX, tileZ, List.of(), maxDhRoadDetail);
        if (!(boolean)available.invoke(osmRoads.invoke(null))) throw new IOException("Tellus road source unavailable");
        Object result = fetch.invoke(generator, minX, minZ, maxX, maxZ, 0, nonBlocking);
        if ((boolean)hadMisses.invoke(result)) {
            // The blocking query can return an empty placeholder on a fetch failure. Its cache
            // records the failure; the following probe distinguishes that case from a rural tile.
            fetch.invoke(generator, minX, minZ, maxX, maxZ, 0, blocking);
            result = fetch.invoke(generator, minX, minZ, maxX, maxZ, 0, nonBlocking);
            if ((boolean)hadMisses.invoke(result)) throw new IOException("Tellus road data is incomplete");
        }
        Map<Long, RoadGeometry.Column> heights = new HashMap<>();
        RoadGeometry geometry = new RoadGeometry(tileX, tileZ, minY, maxY, scale, (x, z) -> {
            long key = ((long)x << 32) | (z & 0xffffffffL);
            RoadGeometry.Column cached = heights.get(key);
            if (cached != null) return cached;
            Object column = waterColumn.invoke(generator, x, z);
            int ground = (int)terrainHeight.invoke(column), water = (int)waterHeight.invoke(column);
            boolean wet = (boolean)hasWater.invoke(column) && water > ground;
            RoadGeometry.Column sampled = new RoadGeometry.Column(ground, wet ? water : ground, wet);
            heights.put(key, sampled);
            return sampled;
        });
        Map<String, Road> roads = new LinkedHashMap<>();
        for (Object feature : (List<?>)features.invoke(result)) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            geometry.append(project(feature), roads);
        }
        return new RoadTile(tileX, tileZ, new ArrayList<>(roads.values()), maxDhRoadDetail);
    }

    private RoadGeometry.Feature project(Object feature) throws ReflectiveOperationException {
        double[] lons = (double[])longitudes.invoke(feature);
        double[] lats = (double[])latitudes.invoke(feature);
        List<RoadGeometry.Position> path = new ArrayList<>(lons.length);
        for (int i = 0; i < lons.length; i++) {
            double x = (double)projectX.invoke(null, lons[i], scale);
            double z = (double)projectZ.invoke(null, lats[i], scale);
            path.add(new RoadGeometry.Position(x, z));
        }
        Object kind = roadClass.invoke(feature);
        int width = Math.max(1, (int)Math.round((int)baseWidth.invoke(kind) * widthFactor()));
        width = (int)effectiveWidth.invoke(null, feature, width, scale);
        int clearance = switch (((Enum<?>)kind).name()) {
            case "MAIN" -> 6;
            case "DIRT" -> 3;
            default -> 5;
        };
        String roadMode = ((Enum<?>)mode.invoke(feature)).name();
        String tag = (String)highway.invoke(feature);
        return new RoadGeometry.Feature((long)wayId.invoke(feature), tag.length() <= 64 ? tag : tag.substring(0, 64),
            roadMode.equals("BRIDGE"), roadMode.equals("TUNNEL"), (int)level.invoke(feature), clearance,
            width, Math.max(0, (int)lanes.invoke(feature)), path);
    }

    static int maxDhDetail(double scale, int configured, int cellMeters) {
        for (int detail = Math.min(24, configured); detail >= 0; detail--) {
            if ((1 << detail) * scale <= cellMeters) return detail;
        }
        return -1;
    }

    static int intProperty(String key, int fallback, int max) {
        try {
            int value = Integer.parseInt(System.getProperty(key, Integer.toString(fallback)));
            return Math.max(1, Math.min(max, value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private double widthFactor() {
        if (scale <= 1) return 1.8;
        if (scale <= 5) return 1.8 - 0.2 * (scale - 1);
        if (scale <= 10) return 1.0 - 0.1 * (scale - 5);
        return 0.25;
    }
}
