package com.yucareux.tellusminimap.client.compat;

import com.yucareux.tellusminimap.TellusMinimap;
import java.lang.reflect.Method;
import net.minecraft.client.gui.screens.Screen;

/** Tellus-version-specific reflective spawnpoint adapter. Reflection never leaks into the map UI. */
final class ReflectiveTellusSpawnAdapter implements WorldCreationSpawnAdapter {
   private final Screen parentScreen;
   private final Object parentObject;
   private final Method applyMethod;
   private final double initialLatitude;
   private final double initialLongitude;

   ReflectiveTellusSpawnAdapter(Screen parentScreen, Object parentObject, Method applyMethod, double initialLatitude, double initialLongitude) {
      this.parentScreen = parentScreen;
      this.parentObject = parentObject;
      this.applyMethod = applyMethod;
      this.initialLatitude = initialLatitude;
      this.initialLongitude = initialLongitude;
   }

   @Override public boolean supported() { return this.parentScreen != null && this.parentObject != null && this.applyMethod != null; }
   @Override public double initialLatitude() { return this.initialLatitude; }
   @Override public double initialLongitude() { return this.initialLongitude; }
   @Override public Screen parentScreen() { return this.parentScreen; }

   @Override
   public boolean apply(double latitude, double longitude) {
      if (!this.supported() || !Double.isFinite(latitude) || !Double.isFinite(longitude)) return false;
      try {
         this.applyMethod.invoke(this.parentObject, latitude, longitude);
         return true;
      } catch (ReflectiveOperationException | RuntimeException error) {
         TellusMinimap.LOGGER.warn("Unable to write Tellus spawnpoint through compatibility adapter", error);
         return false;
      }
   }
}
