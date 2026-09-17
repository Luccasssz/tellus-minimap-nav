package com.yucareux.tellusminimap.common.network;

/** Loader-neutral server world capability/state payload. */
public record WorldInfoData(
    boolean tellusWorld,
    double worldScale,
    double spawnLatitude,
    double spawnLongitude,
    double originLatitude,
    double originLongitude,
    String projectionMode,
    boolean canTeleport
) {
    private static final double FALLBACK_SCALE = 30.0;
    private static final double FALLBACK_LAT = 27.9881;
    private static final double FALLBACK_LON = 86.9250;

    public WorldInfoData {
        worldScale = Double.isFinite(worldScale) && worldScale > 0.0 ? worldScale : FALLBACK_SCALE;
        spawnLatitude = Double.isFinite(spawnLatitude) ? spawnLatitude : FALLBACK_LAT;
        spawnLongitude = Double.isFinite(spawnLongitude) ? spawnLongitude : FALLBACK_LON;
        originLatitude = Double.isFinite(originLatitude) ? originLatitude : 0.0;
        originLongitude = Double.isFinite(originLongitude) ? originLongitude : 0.0;
        projectionMode = "legacy".equalsIgnoreCase(projectionMode) ? "legacy" : "mercator";
    }

    public static WorldInfoData inactive() {
        return new WorldInfoData(false, FALLBACK_SCALE, FALLBACK_LAT, FALLBACK_LON, 0.0, 0.0, "mercator", false);
    }
}
