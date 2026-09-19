package com.yucareux.tellusminimap.compat;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.geo.EarthProjection;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Runtime-only compatibility layer for official Tellus releases.
 *
 * <p>The minimap never links against Tellus classes at compile time. Instead it discovers the
 * small, historically stable geographic surface exposed by official EarthChunkGenerator builds.
 * Supported 1.20.1 and 1.21.1 Tellus sources expose settings(), worldScale(),
 * spawnLatitude(), spawnLongitude(), latitudeFromBlock(), longitudeFromBlock() and
 * getSurfacePosition(...). If future Tellus releases relocate classes but preserve that shape,
 * this bridge keeps working without a minimap rebuild.</p>
 */
public final class TellusWorldBridge {
    private static final String CANONICAL_GENERATOR = "com.yucareux.tellus.worldgen.EarthChunkGenerator";
    private static final String CANONICAL_PROJECTION = "com.yucareux.tellus.worldgen.EarthProjection";
    private static final ConcurrentHashMap<Class<?>, Optional<Accessor>> ACCESSORS = new ConcurrentHashMap<>();

    private TellusWorldBridge() {}

    public static Optional<WorldInfo> worldInfo(ServerLevel level) {
        if (level == null) return Optional.empty();
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        Optional<Accessor> optional = accessor(generator);
        if (optional.isEmpty()) return Optional.empty();
        try {
            Accessor access = optional.get();
            Object settings = access.settings.invoke(generator);
            double scale = number(access.worldScale.invoke(settings));
            double spawnLat = number(access.spawnLatitude.invoke(settings));
            double spawnLon = number(access.spawnLongitude.invoke(settings));
            double originLat = number(access.latitudeFromBlock.invoke(generator, 0.0));
            double originLon = number(access.longitudeFromBlock.invoke(generator, 0.0));
            if (!(Double.isFinite(scale) && scale > 0.0 && Double.isFinite(spawnLat) && Double.isFinite(spawnLon)
                && Double.isFinite(originLat) && Double.isFinite(originLon))) {
                return Optional.empty();
            }
            return Optional.of(new WorldInfo(
                scale, spawnLat, spawnLon, originLat, EarthProjection.wrapLongitude(originLon),
                projectionMode(generator, access, scale, originLat)
            ));
        } catch (ReflectiveOperationException | RuntimeException error) {
            TellusMinimap.LOGGER.debug("Unable to read Tellus world settings through compatibility bridge", error);
            return Optional.empty();
        }
    }

    public static Optional<GeoPoint> geoPoint(ServerLevel level, double blockX, double blockZ) {
        if (level == null) return Optional.empty();
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        Optional<Accessor> optional = accessor(generator);
        if (optional.isEmpty()) return Optional.empty();
        try {
            Accessor access = optional.get();
            double latitude = number(access.latitudeFromBlock.invoke(generator, blockZ));
            double longitude = number(access.longitudeFromBlock.invoke(generator, blockX));
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) return Optional.empty();
            return Optional.of(new GeoPoint(latitude, longitude));
        } catch (ReflectiveOperationException | RuntimeException error) {
            TellusMinimap.LOGGER.debug("Unable to convert Tellus block coordinates through compatibility bridge", error);
            return Optional.empty();
        }
    }

    /** Resolve a safe server-side teleport target without depending on Tellus networking. */
    public static Optional<BlockPos> surfaceTarget(ServerLevel level, double latitude, double longitude) {
        if (level == null || !Double.isFinite(latitude) || !Double.isFinite(longitude)) return Optional.empty();
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        Optional<Accessor> optional = accessor(generator);
        if (optional.isEmpty()) return Optional.empty();

        double lat = Math.max(-EarthProjection.MAX_MERCATOR_LATITUDE, Math.min(EarthProjection.MAX_MERCATOR_LATITUDE, latitude));
        double lon = Math.max(-180.0, Math.min(180.0, longitude));
        Accessor access = optional.get();
        if (access.surfacePosition != null) {
            try {
                Object value = access.surfacePosition.invoke(generator, level, lat, lon);
                if (value instanceof BlockPos pos) return Optional.of(pos);
                TellusMinimap.LOGGER.warn("Tellus surface resolver returned no valid target");
                return Optional.empty();
            } catch (InvocationTargetException error) {
                TellusMinimap.LOGGER.warn("Tellus rejected or failed to resolve the teleport target", error.getCause());
                return Optional.empty();
            } catch (ReflectiveOperationException | RuntimeException error) {
                TellusMinimap.LOGGER.warn("Unable to invoke Tellus surface resolver", error);
                return Optional.empty();
            }
        }

        // Compatibility fallback for a future release that keeps the geographic settings but
        // renames/removes getSurfacePosition. X/Z remain exact for the current Tellus projection;
        // Y is resolved by Minecraft's heightmap after the destination chunk is available.
        Optional<WorldInfo> info = worldInfo(level);
        if (info.isEmpty()) return Optional.empty();
        WorldInfo world = info.get();
        double x = EarthProjection.longitudeToBlockX(lon, world.worldScale(), world.originLongitude());
        double z = EarthProjection.latToBlockZ(lat, world.worldScale(), world.projectionMode(), world.originLatitude());
        if (!Double.isFinite(x) || !Double.isFinite(z)) return Optional.empty();
        int blockX = (int)Math.floor(x);
        int blockZ = (int)Math.floor(z);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ) + 1;
        y = Math.max(ServerMinecraftCompat.minY(level), Math.min(ServerMinecraftCompat.maxYInclusive(level), y));
        return Optional.of(new BlockPos(blockX, y, blockZ));
    }

    public static boolean isTellusWorld(ServerLevel level) {
        return level != null && accessor(level.getChunkSource().getGenerator()).isPresent();
    }

    private static Optional<Accessor> accessor(ChunkGenerator generator) {
        if (generator == null) return Optional.empty();
        return ACCESSORS.computeIfAbsent(generator.getClass(), TellusWorldBridge::discover);
    }

    private static Optional<Accessor> discover(Class<?> generatorClass) {
        try {
            // Avoid false positives while still permitting package relocation.
            boolean plausible = CANONICAL_GENERATOR.equals(generatorClass.getName())
                || generatorClass.getSimpleName().equals("EarthChunkGenerator")
                || generatorClass.getName().toLowerCase().contains("tellus");
            if (!plausible) return Optional.empty();

            Method settings = generatorClass.getMethod("settings");
            Class<?> settingsClass = settings.getReturnType();
            Method worldScale = settingsClass.getMethod("worldScale");
            Method spawnLatitude = settingsClass.getMethod("spawnLatitude");
            Method spawnLongitude = settingsClass.getMethod("spawnLongitude");
            Method latitudeFromBlock = generatorClass.getMethod("latitudeFromBlock", double.class);
            Method longitudeFromBlock = generatorClass.getMethod("longitudeFromBlock", double.class);
            Method surfacePosition = findSurfacePosition(generatorClass);

            TellusMinimap.LOGGER.info(
                "Tellus compatibility bridge attached to {} (surfaceTarget={})",
                generatorClass.getName(), surfacePosition != null
            );
            return Optional.of(new Accessor(settings, worldScale, spawnLatitude, spawnLongitude, latitudeFromBlock, longitudeFromBlock, surfacePosition));
        } catch (ReflectiveOperationException error) {
            if (generatorClass.getName().toLowerCase().contains("tellus") || generatorClass.getSimpleName().equals("EarthChunkGenerator")) {
                TellusMinimap.LOGGER.warn("Tellus generator was found but its map compatibility surface changed: {}", generatorClass.getName());
                TellusMinimap.LOGGER.debug("Tellus compatibility discovery failure", error);
            }
            return Optional.empty();
        }
    }

    private static Method findSurfacePosition(Class<?> generatorClass) {
        try {
            return generatorClass.getMethod("getSurfacePosition", LevelHeightAccessor.class, double.class, double.class);
        } catch (ReflectiveOperationException ignored) {
            return Arrays.stream(generatorClass.getMethods())
                .filter(method -> method.getName().equals("getSurfacePosition"))
                .filter(method -> method.getParameterCount() == 3)
                .filter(method -> method.getParameterTypes()[1] == double.class && method.getParameterTypes()[2] == double.class)
                .filter(method -> BlockPos.class.isAssignableFrom(method.getReturnType()))
                .findFirst().orElse(null);
        }
    }

    private static String projectionMode(ChunkGenerator generator, Accessor access, double scale, double originLatitude) {
        ClassLoader loader = generator.getClass().getClassLoader();
        for (String className : new String[] { CANONICAL_PROJECTION, generator.getClass().getPackageName() + ".EarthProjection" }) {
            try {
                Class<?> projection = Class.forName(className, false, loader);
                Method method = projection.getMethod("projectionModeId");
                if (Modifier.isStatic(method.getModifiers())) {
                    Object value = method.invoke(null);
                    if (value instanceof String text && !text.isBlank()) return text;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
        }

        // If a future Tellus moves/renames EarthProjection, infer the mode from Tellus' own
        // latitude conversion instead of silently assuming Mercator. This keeps old and new
        // worlds aligned while preserving the reflection-only compatibility boundary.
        try {
            double sampleZ = -60.0 * EarthProjection.blocksPerDegree(scale);
            double actual = number(access.latitudeFromBlock.invoke(generator, sampleZ));
            if (Double.isFinite(actual)) {
                double legacy = EarthProjection.blockZToLat(sampleZ, scale, "legacy", originLatitude);
                double mercator = EarthProjection.blockZToLat(sampleZ, scale, "mercator", originLatitude);
                if (Math.abs(actual - legacy) + 1.0e-6 < Math.abs(actual - mercator)) return "legacy";
                if (Math.abs(actual - mercator) + 1.0e-6 < Math.abs(actual - legacy)) return "mercator";
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return "mercator";
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : Double.NaN;
    }

    private record Accessor(
        Method settings, Method worldScale, Method spawnLatitude, Method spawnLongitude,
        Method latitudeFromBlock, Method longitudeFromBlock, Method surfacePosition
    ) {}

    public record WorldInfo(
        double worldScale, double spawnLatitude, double spawnLongitude,
        double originLatitude, double originLongitude, String projectionMode
    ) {}
    public record GeoPoint(double latitude, double longitude) {}
}
