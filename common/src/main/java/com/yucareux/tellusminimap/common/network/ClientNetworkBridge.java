package com.yucareux.tellusminimap.common.network;

import java.util.Objects;

/** Loader-neutral client transport hook installed by the active Fabric/Forge/NeoForge adapter. */
public final class ClientNetworkBridge {
    public interface Transport {
        boolean canTeleport();
        void sendTeleport(TeleportRequest request);
    }

    private static final Transport NOOP = new Transport() {
        @Override public boolean canTeleport() { return false; }
        @Override public void sendTeleport(TeleportRequest request) {}
    };
    private static volatile Transport transport = NOOP;

    private ClientNetworkBridge() {}

    public static void install(Transport value) {
        transport = Objects.requireNonNullElse(value, NOOP);
    }

    public static void reset() {
        transport = NOOP;
    }

    public static boolean canTeleport() {
        return transport.canTeleport();
    }

    public static void sendTeleport(double latitude, double longitude) {
        TeleportRequest request = new TeleportRequest(latitude, longitude);
        if (request.valid()) transport.sendTeleport(request);
    }
}
