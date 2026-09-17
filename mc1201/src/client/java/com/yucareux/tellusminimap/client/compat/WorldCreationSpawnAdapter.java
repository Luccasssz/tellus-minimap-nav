package com.yucareux.tellusminimap.client.compat;

import net.minecraft.client.gui.screens.Screen;

/** Stable UI-facing contract for reading/writing the Tellus world-creation spawnpoint. */
public interface WorldCreationSpawnAdapter {
   boolean supported();
   double initialLatitude();
   double initialLongitude();
   Screen parentScreen();
   boolean apply(double latitude, double longitude);
}
