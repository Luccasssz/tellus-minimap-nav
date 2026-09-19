package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.TellusWorldCreationBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Loader-neutral hook that replaces Tellus' Set Spawnpoint map with the Tellus Minimap map UI. */
public final class WorldCreationMinimapIntegration {
   private WorldCreationMinimapIntegration() {}

   public static void afterScreenInit(Minecraft client, Screen screen) {
      if (client == null || screen == null || !TellusWorldCreationBridge.isTellusSpawnpointScreen(screen)) return;
      TellusWorldCreationBridge.targetFromSpawnpointScreen(screen).ifPresent(target ->
         client.execute(() -> {
            if (client.gui.screen() == screen) client.gui.setScreen(new WorldCreationMinimapScreen(target));
         })
      );
   }
}
