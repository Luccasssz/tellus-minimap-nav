package com.yucareux.tellusminimap.common.player;

/** Compact wire quantization shared by every loader target. */
public final class PlayerGeoQuantizer {
    public static final double MAX_LATITUDE = 85.05112878;
    public static final int GEO_SCALE = 100_000; // ~1.11 m latitude precision.
    private static final int LAT_OFFSET = 90 * GEO_SCALE;
    private static final int LON_OFFSET = 180 * GEO_SCALE;
    private static final double YAW_SCALE = 65536.0 / 360.0;

    private PlayerGeoQuantizer() {}

    public static int encodeLatitude(double latitude) {
        double clamped = clampFinite(latitude, -MAX_LATITUDE, MAX_LATITUDE, 0.0);
        return (int)Math.round(clamped * GEO_SCALE);
    }

    public static int encodeLongitude(double longitude) {
        double normalized = normalizeLongitude(longitude);
        return (int)Math.round(normalized * GEO_SCALE);
    }

    public static int encodeYaw(float yaw) {
        double safe = Float.isFinite(yaw) ? yaw : 0.0;
        double normalized = ((safe % 360.0) + 360.0) % 360.0;
        return ((int)Math.round(normalized * YAW_SCALE)) & 0xFFFF;
    }

    public static double decodeLatitude(int value) { return value / (double)GEO_SCALE; }
    public static double decodeLongitude(int value) { return value / (double)GEO_SCALE; }
    public static float decodeYaw(int value) { return (float)((value & 0xFFFF) * 360.0 / 65536.0); }

    /** Non-negative values make FriendlyByteBuf varints compact. */
    public static int latitudeToWire(int encodedLatitude) { return encodedLatitude + LAT_OFFSET; }
    public static int latitudeFromWire(int wire) { return wire - LAT_OFFSET; }
    public static int longitudeToWire(int encodedLongitude) { return encodedLongitude + LON_OFFSET; }
    public static int longitudeFromWire(int wire) { return wire - LON_OFFSET; }

    public static boolean materiallyChanged(int oldLat, int oldLon, int oldYaw, int newLat, int newLon, int newYaw) {
        // One quantized geographic unit is about one metre. Avoid re-sending sub-two-metre jitter.
        if (Math.abs(newLat - oldLat) >= 2 || Math.abs(newLon - oldLon) >= 2) return true;
        int yawDelta = Math.abs((newYaw & 0xFFFF) - (oldYaw & 0xFFFF));
        yawDelta = Math.min(yawDelta, 65536 - yawDelta);
        return yawDelta >= 364; // ~2 degrees.
    }

    private static double normalizeLongitude(double longitude) {
        if (!Double.isFinite(longitude)) return 0.0;
        double wrapped = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return wrapped == 180.0 ? -180.0 : wrapped;
    }

    private static double clampFinite(double value, double min, double max, double fallback) {
        if (!Double.isFinite(value)) return fallback;
        return Math.max(min, Math.min(max, value));
    }
}
