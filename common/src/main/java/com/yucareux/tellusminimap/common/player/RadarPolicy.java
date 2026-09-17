package com.yucareux.tellusminimap.common.player;

import java.util.Locale;

/** Server-authoritative visibility policy for remote player markers. */
public enum RadarPolicy {
    OFF,
    LOCAL,
    TEAM,
    ALL;

    public static RadarPolicy parse(String value, RadarPolicy fallback) {
        RadarPolicy safeFallback = fallback == null ? ALL : fallback;
        if (value == null || value.isBlank()) return safeFallback;
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return safeFallback;
        }
    }
}
