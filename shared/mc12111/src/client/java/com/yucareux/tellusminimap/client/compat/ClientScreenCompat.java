package com.yucareux.tellusminimap.client.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

public final class ClientScreenCompat {
   private ClientScreenCompat() {}

   public static void renderBackground(Screen screen, GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
      // Screen.renderWithTooltipAndSubtitles already draws the background before render.
      // Keep shared screen callers compatible without requesting a second blur this frame.
   }
}
