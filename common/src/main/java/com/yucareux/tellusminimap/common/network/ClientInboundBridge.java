package com.yucareux.tellusminimap.common.network;

import java.util.Objects;

/** Loader-neutral S2C sink. Platform networking can stay dedicated-server safe. */
public final class ClientInboundBridge {
    public interface Sink {
        void worldInfo(WorldInfoData data);
        void playerPositions(PlayerPositionsUpdate update);
    }

    private static final Sink NOOP = new Sink() {
        @Override public void worldInfo(WorldInfoData data) {}
        @Override public void playerPositions(PlayerPositionsUpdate update) {}
    };
    private static volatile Sink sink = NOOP;

    private ClientInboundBridge() {}

    public static void install(Sink value) { sink = Objects.requireNonNullElse(value, NOOP); }
    public static void reset() { sink = NOOP; }
    public static void worldInfo(WorldInfoData data) { sink.worldInfo(data); }
    public static void playerPositions(PlayerPositionsUpdate update) { sink.playerPositions(update); }
}
