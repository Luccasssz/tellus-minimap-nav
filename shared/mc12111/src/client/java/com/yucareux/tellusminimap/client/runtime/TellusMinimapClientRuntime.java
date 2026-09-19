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
    private static final String TELLUS_EARTH_TELEPORT_SCREEN =
        "com.yucareux.tellus.client.screen.EarthTeleportScreen";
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
            KeyMapping.Category.register(net.minecraft.resources.Identifier.fromNamespaceAndPath("tellus_minimap", "map"))
        );
    }

    public static void startClientTick(Minecraft client, KeyMapping openMap) {
        if (client == null || openMap == null) return;
        while (openMap.consumeClick()) {
            if (client.screen == null && client.player != null && ClientGeoState.isTellusWorld()) {
                EarthMapScreen.openFromPlayer(null);
                pendingMapOpenOverrideTicks = MAP_OPEN_OVERRIDE_TICKS;
            }
        }
    }

    public static void endClientTick(Minecraft client) {
        if (pendingMapOpenOverrideTicks > 0) {
            pendingMapOpenOverrideTicks--;
            Screen screen = client.screen;
            if (screen != null && TELLUS_EARTH_TELEPORT_SCREEN.equals(screen.getClass().getName())) {
                EarthMapScreen.openFromPlayer(null);
                pendingMapOpenOverrideTicks = 0;
            }
        }
        ClientMapNavigationState.onClientTick(client);
        ClientMinimapState.tickPersistence();
        ClientAtlasState.tickPersistence();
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
        ClientMinimapState.flushPersistence();
        ClientAtlasState.flushPersistence();
        ClientGeoState.clear();
        ClientPlayerPositionState.clear();
        ClientMapNavigationState.clearSession();
        AtlasSession.get().clearSession();
        pendingMapOpenOverrideTicks = 0;
        if (overlay != null) overlay.resetSession();
    }

    public static void screenInitialized(Minecraft client, Screen screen) {
        WorldCreationMinimapIntegration.afterScreenInit(client, screen);
    }
}
