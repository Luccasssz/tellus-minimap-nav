package com.yucareux.tellusminimap.client.compat;

import com.yucareux.tellusminimap.TellusMinimap;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.client.gui.screens.Screen;

/** Reflection-only bridge to Tellus' EarthCustomizeScreen spawnpoint API. */
public final class TellusWorldCreationBridge {
   public static final String SPAWNPOINT_SCREEN = "com.yucareux.tellus.client.screen.EarthSpawnpointScreen";
   private static final String CUSTOMIZE_SCREEN = "com.yucareux.tellus.client.screen.EarthCustomizeScreen";

   private TellusWorldCreationBridge() {}

   public static boolean isTellusSpawnpointScreen(Screen screen) {
      return screen != null && SPAWNPOINT_SCREEN.equals(screen.getClass().getName());
   }

   public static Optional<WorldCreationSpawnAdapter> targetFromSpawnpointScreen(Screen spawnpointScreen) {
      if (!isTellusSpawnpointScreen(spawnpointScreen)) return Optional.empty();
      try {
         Field parentField = findField(spawnpointScreen.getClass(), "parent");
         if (parentField == null) return Optional.empty();
         parentField.setAccessible(true);
         Object parent = parentField.get(spawnpointScreen);
         if (!(parent instanceof Screen parentScreen)) return Optional.empty();
         if (!CUSTOMIZE_SCREEN.equals(parent.getClass().getName()) && !parent.getClass().getSimpleName().equals("EarthCustomizeScreen")) {
            return Optional.empty();
         }
         Method getLatitude = parent.getClass().getMethod("getSpawnLatitude");
         Method getLongitude = parent.getClass().getMethod("getSpawnLongitude");
         Method apply = parent.getClass().getMethod("applySpawnpoint", double.class, double.class);
         double latitude = number(getLatitude.invoke(parent));
         double longitude = number(getLongitude.invoke(parent));
         if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) return Optional.empty();
         return Optional.of(new ReflectiveTellusSpawnAdapter(parentScreen, parent, apply, latitude, longitude));
      } catch (ReflectiveOperationException | RuntimeException error) {
         TellusMinimap.LOGGER.debug("Unable to attach to Tellus world-creation spawnpoint screen", error);
         return Optional.empty();
      }
   }

   private static Field findField(Class<?> type, String name) {
      for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
         try { return cursor.getDeclaredField(name); }
         catch (NoSuchFieldException ignored) {}
      }
      return null;
   }

   private static double number(Object value) {
      return value instanceof Number number ? number.doubleValue() : Double.NaN;
   }

}
