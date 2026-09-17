package com.yucareux.tellusminimap.client.compat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/**
 * Small reflection boundary for Screen methods whose descriptors changed between 1.20.1 and
 * 1.21.1. Keeping the version split here lets the actual screen implementations stay shared.
 */
public final class ClientScreenCompat {
   private static final Method MODERN_BACKGROUND = findBackground(
      GuiGraphics.class, int.class, int.class, float.class
   );
   private static final Method LEGACY_BACKGROUND = findBackground(GuiGraphics.class);

   private ClientScreenCompat() {}

   public static void renderBackground(
      Screen screen, GuiGraphics graphics, int mouseX, int mouseY, float partialTick
   ) {
      if (screen == null || graphics == null) return;
      if (MODERN_BACKGROUND != null) {
         invoke(MODERN_BACKGROUND, screen, graphics, mouseX, mouseY, partialTick);
         return;
      }
      if (LEGACY_BACKGROUND != null) {
         invoke(LEGACY_BACKGROUND, screen, graphics);
         return;
      }
      // Defensive fallback for an unexpected mapping/API change. This path should never be used by
      // either supported Minecraft line, but leaving the screen readable is better than crashing.
      graphics.fill(0, 0, screen.width, screen.height, 0xD0101010);
   }

   private static Method findBackground(Class<?>... parameters) {
      try {
         return Screen.class.getMethod("renderBackground", parameters);
      } catch (ReflectiveOperationException | RuntimeException ignored) {
         return null;
      }
   }

   private static void invoke(Method method, Screen screen, Object... arguments) {
      try {
         method.invoke(screen, arguments);
      } catch (IllegalAccessException error) {
         throw new IllegalStateException("Unable to access Minecraft screen background renderer", error);
      } catch (InvocationTargetException error) {
         Throwable cause = error.getCause();
         if (cause instanceof RuntimeException runtime) throw runtime;
         if (cause instanceof Error fatal) throw fatal;
         throw new IllegalStateException("Minecraft screen background renderer failed", cause);
      }
   }
}
