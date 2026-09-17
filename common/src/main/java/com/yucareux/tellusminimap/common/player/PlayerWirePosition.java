package com.yucareux.tellusminimap.common.player;

import java.util.Objects;
import java.util.UUID;

/** Loader-neutral representation of one player marker on the network wire. */
public record PlayerWirePosition(UUID uuid, String name, int latitudeQ, int longitudeQ, int yawQ) {
    public PlayerWirePosition {
        Objects.requireNonNull(uuid, "uuid");
        name = sanitize(name, 48);
        yawQ &= 0xFFFF;
    }

    public static PlayerWirePosition of(UUID uuid, String name, double latitude, double longitude, float yaw) {
        return new PlayerWirePosition(
            uuid,
            name,
            PlayerGeoQuantizer.encodeLatitude(latitude),
            PlayerGeoQuantizer.encodeLongitude(longitude),
            PlayerGeoQuantizer.encodeYaw(yaw)
        );
    }

    public double latitude() { return PlayerGeoQuantizer.decodeLatitude(this.latitudeQ); }
    public double longitude() { return PlayerGeoQuantizer.decodeLongitude(this.longitudeQ); }
    public float yaw() { return PlayerGeoQuantizer.decodeYaw(this.yawQ); }

    public boolean materiallyDifferent(PlayerWirePosition other) {
        if (other == null) return true;
        if (!this.uuid.equals(other.uuid) || !this.name.equals(other.name)) return true;
        return PlayerGeoQuantizer.materiallyChanged(
            other.latitudeQ, other.longitudeQ, other.yawQ,
            this.latitudeQ, this.longitudeQ, this.yawQ
        );
    }

    private static String sanitize(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() <= max ? text : text.substring(0, max);
    }
}
