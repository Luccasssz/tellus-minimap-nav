package com.yucareux.tellusminimap.common.network;

/** Loader-neutral teleport request emitted by the full map. */
public record TeleportRequest(double latitude, double longitude) {
    public boolean valid() {
        return Double.isFinite(latitude) && Double.isFinite(longitude)
            && latitude >= -90.0 && latitude <= 90.0
            && longitude >= -180.0 && longitude <= 180.0;
    }
}
