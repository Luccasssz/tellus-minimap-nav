package com.yucareux.tellusminimap.client.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/** Compatibility hook for shared screen callers on Minecraft 1.20.1 and 1.21.1. */
public final class ClientScreenCompat {
   private ClientScreenCompat() {}

   public static void renderBackground(
      Screen screen, GuiGraphics graphics, int mouseX, int mouseY, float partialTick
   ) {
      // Minecraft's Screen render pipeline already renders its background before invoking
      // Screen.render. Calling Screen.renderBackground here requests a second blur pass and,
      // on 1.21.1 NeoForge, blurs the labels drawn earlier in the same GUI frame.
   }
}
