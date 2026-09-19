package com.yucareux.tellusminimap.client.runtime;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.mojang.blaze3d.platform.InputConstants;
import com.yucareux.tellusminimap.client.atlas.AtlasSession;
import com.yucareux.tellusminimap.client.atlas.ClientAtlasState;
import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.minimap.ClientMapNavigationState;
import com.yucareux.tellusminimap.client.minimap.ClientMinimapState;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapOverlay;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapSettings;
import com.yucareux.tellusminimap.client.player.ClientPlayerPositionState;
import com.yucareux.tellusminimap.client.screen.EarthMapScreen;
import com.yucareux.tellusminimap.client.screen.WorldCreationMinimapIntegration;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.common.network.WorldInfoData;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import java.nio.file.Path;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

/** Shared client lifecycle used by all supported loaders. Platform adapters only register events and packets. */
public final class TellusMinimapClientRuntime {
    private static final String TELLUS_EARTH_TELEPORT_SCREEN = "com.yucareux.tellus.client.screen.EarthTeleportScreen";
    private static final int MAP_OPEN_OVERRIDE_TICKS = 40;
    private static int pendingMapOpenOverrideTicks;

    private TellusMinimapClientRuntime() {}

    public static TellusMinimapOverlay initialize(Path gameDir, Path configDir) {
        RuntimePaths.configure(gameDir, configDir);
        String amapKey = ClientConfig.configuredAMapWebKey();
        if (!amapKey.isBlank() && System.getProperty("tellusminimap.map.amapKey", "").isBlank()) {
            System.setProperty("tellusminimap.map.amapKey", amapKey);
        }
        return new TellusMinimapOverlay(TellusMinimapSettings.get());
    }

    public static KeyMapping createOpenMapKey() {
        return new KeyMapping(
            "key.tellus_minimap.open_map",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_M,
            "category.tellus_minimap"
        );
    }

    public static void startClientTick(Minecraft client, KeyMapping openMap) {
        if (client == null || openMap == null) return;
        while (openMap.consumeClick()) {
            if (client.screen == null && client.player != null && ClientGeoState.isTellusWorld()) {
                // Tellus also binds M and can open its map from a later network payload.
                // Keep the request source briefly so only this competing open is redirected.
                pendingMapOpenOverrideTicks = MAP_OPEN_OVERRIDE_TICKS;
                EarthMapScreen.openFromPlayer(null);
            }
        }
    }

    public static void endClientTick(Minecraft client) {
        redirectCompetingTellusMap(client);
        ClientMapNavigationState.onClientTick(client);
        ClientMinimapState.tickPersistence();
        ClientAtlasState.tickPersistence();
    }

    private static void redirectCompetingTellusMap(Minecraft client) {
        if (pendingMapOpenOverrideTicks <= 0) return;

        pendingMapOpenOverrideTicks--;
        if (client == null || client.player == null || !ClientGeoState.isTellusWorld() || client.screen == null) return;
        if (!TELLUS_EARTH_TELEPORT_SCREEN.equals(client.screen.getClass().getName())) return;

        pendingMapOpenOverrideTicks = 0;
        EarthMapScreen.openFromPlayer(null);
    }

    public static void worldInfo(WorldInfoData data, TellusMinimapOverlay overlay) {
        boolean wasTellusWorld = ClientGeoState.isTellusWorld();
        ClientGeoState.update(data);
        if (wasTellusWorld && !ClientGeoState.isTellusWorld()) {
            ClientPlayerPositionState.clear();
            AtlasSession.get().clearSession();
            if (overlay != null) overlay.resetSession();
        }
    }

    public static void playerPositions(PlayerPositionsUpdate update) {
        ClientPlayerPositionState.update(update);
    }

    public static void disconnected(TellusMinimapOverlay overlay) {
        pendingMapOpenOverrideTicks = 0;
        ClientMinimapState.flushPersistence();
        ClientAtlasState.flushPersistence();
        ClientGeoState.clear();
        ClientPlayerPositionState.clear();
        ClientMapNavigationState.clearSession();
        AtlasSession.get().clearSession();
        if (overlay != null) overlay.resetSession();
    }

    public static void screenInitialized(Minecraft client, Screen screen) {
        WorldCreationMinimapIntegration.afterScreenInit(client, screen);
    }
}
