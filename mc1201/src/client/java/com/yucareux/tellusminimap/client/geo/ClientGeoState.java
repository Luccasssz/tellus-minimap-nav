package com.yucareux.tellusminimap.client.geo;

import com.yucareux.tellusminimap.geo.EarthProjection;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

public final class ClientGeoState {
    private static final double FALLBACK_WORLD_SCALE = 30.0;
    private static volatile boolean tellusWorld;
    private static volatile double worldScale = FALLBACK_WORLD_SCALE;
    private static volatile double spawnLatitude = 27.9881;
    private static volatile double spawnLongitude = 86.9250;
    private static volatile double originLatitude;
    private static volatile double originLongitude;
    private static volatile String projectionMode = "mercator";
    private static volatile boolean canTeleport;

    private ClientGeoState() {}

    public static void update(WorldInfoData payload) {
        if (payload == null || !payload.tellusWorld()) {
            clear();
            return;
        }
        tellusWorld = true;
        worldScale = sanitizeWorldScale(payload.worldScale());
        spawnLatitude = clampLatitude(sanitizeCoordinate(payload.spawnLatitude(), spawnLatitude));
        spawnLongitude = clampLongitude(sanitizeCoordinate(payload.spawnLongitude(), spawnLongitude));
        originLatitude = clampLatitude(sanitizeCoordinate(payload.originLatitude(), 0.0));
        originLongitude = clampLongitude(sanitizeCoordinate(payload.originLongitude(), 0.0));
        projectionMode = "legacy".equalsIgnoreCase(payload.projectionMode()) ? "legacy" : "mercator";
        canTeleport = payload.canTeleport();
    }

    public static void clear() {
        tellusWorld = false;
        worldScale = FALLBACK_WORLD_SCALE;
        spawnLatitude = 27.9881;
        spawnLongitude = 86.9250;
        originLatitude = 0.0;
        originLongitude = 0.0;
        projectionMode = "mercator";
        canTeleport = false;
    }

    public static boolean isTellusWorld() { return tellusWorld; }
    public static double worldScale() { return sanitizeWorldScale(worldScale); }
    public static double worldScaleOr(double fallback) { return tellusWorld ? worldScale() : sanitizeWorldScale(fallback); }
    public static double spawnLatitude() { return spawnLatitude; }
    public static double spawnLongitude() { return spawnLongitude; }
    public static double originLatitude() { return originLatitude; }
    public static double originLongitude() { return originLongitude; }
    public static String projectionMode() { return projectionMode; }
    public static boolean canTeleport() { return tellusWorld && canTeleport; }

    public static GeoPoint playerGeoPoint(LocalPlayer player) { return entityGeoPoint(player); }

    public static GeoPoint entityGeoPoint(Entity entity) {
        double scale = worldScale();
        double blocksPerDegree = EarthProjection.blocksPerDegree(scale);
        if (entity == null || blocksPerDegree <= 0.0) return new GeoPoint(spawnLatitude, spawnLongitude);
        double longitude = EarthProjection.blockXToLongitude(entity.getX(), scale, originLongitude);
        double latitude = EarthProjection.blockZToLat(entity.getZ(), scale, projectionMode, originLatitude);
        if (!Double.isFinite(latitude)) latitude = spawnLatitude;
        if (!Double.isFinite(longitude)) longitude = spawnLongitude;
        return new GeoPoint(clampLatitude(latitude), clampLongitude(longitude));
    }

    private static double sanitizeWorldScale(double value) {
        return Double.isFinite(value) && value >= 0.1 && value <= 100000.0 ? value : FALLBACK_WORLD_SCALE;
    }
    private static double sanitizeCoordinate(double value, double fallback) { return Double.isFinite(value) ? value : fallback; }
    private static double clampLatitude(double latitude) { return Mth.clamp(latitude, -85.05112878, 85.05112878); }
    private static double clampLongitude(double longitude) {
        if (!Double.isFinite(longitude)) return 0.0;
        double wrapped = longitude % 360.0;
        if (wrapped > 180.0) wrapped -= 360.0;
        else if (wrapped < -180.0) wrapped += 360.0;
        return wrapped;
    }

    public record GeoPoint(double latitude, double longitude) {}
}
