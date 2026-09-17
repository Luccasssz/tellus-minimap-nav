package com.yucareux.tellusminimap.common.network;

import com.yucareux.tellusminimap.common.player.PlayerWirePosition;
import java.util.List;
import java.util.UUID;

/** Loader-neutral full/delta player radar update. */
public record PlayerPositionsUpdate(boolean full, List<PlayerWirePosition> players, List<UUID> removed) {
    public static final int MAX_PLAYERS = 128;
    public static final int MAX_REMOVED = 128;

    public PlayerPositionsUpdate {
        players = bounded(players, MAX_PLAYERS);
        removed = bounded(removed, MAX_REMOVED);
    }

    public static PlayerPositionsUpdate full(List<PlayerWirePosition> players) {
        return new PlayerPositionsUpdate(true, players, List.of());
    }

    public static PlayerPositionsUpdate delta(List<PlayerWirePosition> upserts, List<UUID> removed) {
        return new PlayerPositionsUpdate(false, upserts, removed);
    }

    public static PlayerPositionsUpdate empty() {
        return full(List.of());
    }

    private static <T> List<T> bounded(List<T> values, int maximum) {
        if (values == null || values.isEmpty()) return List.of();
        return List.copyOf(values.subList(0, Math.min(maximum, values.size())));
    }
}
