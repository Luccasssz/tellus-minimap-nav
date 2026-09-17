package com.yucareux.tellusminimap.geo;

/** Version-independent Tellus geographic projection math used by compatibility fallbacks. */
public final class EarthProjection {
    public static final double METERS_PER_DEGREE = 111319.49166666667;
    public static final double MAX_MERCATOR_LATITUDE = 85.05112878;
    private static final double EARTH_RADIUS_METERS = METERS_PER_DEGREE * 180.0 / Math.PI;

    private EarthProjection() {}

    public static double blocksPerDegree(double worldScale) {
        return worldScale <= 0.0 ? 0.0 : METERS_PER_DEGREE / worldScale;
    }

    public static double longitudeToBlockX(double longitude, double worldScale) {
        return longitudeToBlockX(longitude, worldScale, 0.0);
    }

    public static double longitudeToBlockX(double longitude, double worldScale, double originLongitude) {
        if (worldScale <= 0.0) return 0.0;
        return wrappedLongitudeDelta(longitude, originLongitude) * METERS_PER_DEGREE / worldScale;
    }

    public static double blockXToLongitude(double blockX, double worldScale) {
        return blockXToLongitude(blockX, worldScale, 0.0);
    }

    public static double blockXToLongitude(double blockX, double worldScale, double originLongitude) {
        if (worldScale <= 0.0) return wrapLongitude(originLongitude);
        return wrapLongitude(originLongitude + blockX * worldScale / METERS_PER_DEGREE);
    }

    public static double latToBlockZ(double latitude, double worldScale, String projectionMode) {
        return latToBlockZ(latitude, worldScale, projectionMode, 0.0);
    }

    public static double latToBlockZ(double latitude, double worldScale, String projectionMode, double originLatitude) {
        if (worldScale <= 0.0) return 0.0;
        double lat = clampLatitude(latitude);
        double origin = clampLatitude(originLatitude);
        if ("legacy".equalsIgnoreCase(projectionMode)) return -(lat - origin) * blocksPerDegree(worldScale);
        return -(mercatorY(lat) - mercatorY(origin)) / worldScale;
    }

    public static double blockZToLat(double blockZ, double worldScale, String projectionMode) {
        return blockZToLat(blockZ, worldScale, projectionMode, 0.0);
    }

    public static double blockZToLat(double blockZ, double worldScale, String projectionMode, double originLatitude) {
        if (worldScale <= 0.0) return clampLatitude(originLatitude);
        double origin = clampLatitude(originLatitude);
        if ("legacy".equalsIgnoreCase(projectionMode)) return clampLatitude(origin - blockZ / blocksPerDegree(worldScale));
        double mercatorY = mercatorY(origin) - blockZ * worldScale;
        double latitudeRad = Math.atan(Math.sinh(mercatorY / EARTH_RADIUS_METERS));
        return clampLatitude(Math.toDegrees(latitudeRad));
    }

    public static double clampLatitude(double latitude) {
        return Math.max(-MAX_MERCATOR_LATITUDE, Math.min(MAX_MERCATOR_LATITUDE, latitude));
    }

    public static double wrapLongitude(double longitude) {
        if (!Double.isFinite(longitude)) return 0.0;
        double wrapped = longitude % 360.0;
        if (wrapped > 180.0) wrapped -= 360.0;
        else if (wrapped < -180.0) wrapped += 360.0;
        return wrapped;
    }

    private static double wrappedLongitudeDelta(double longitude, double originLongitude) {
        return wrapLongitude(longitude - originLongitude);
    }

    private static double mercatorY(double latitude) {
        double latitudeRad = Math.toRadians(clampLatitude(latitude));
        return EARTH_RADIUS_METERS * Math.log(Math.tan(Math.PI * 0.25 + latitudeRad * 0.5));
    }
}
