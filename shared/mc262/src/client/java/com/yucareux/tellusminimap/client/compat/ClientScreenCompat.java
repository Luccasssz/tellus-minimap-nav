package com.yucareux.tellusminimap.client.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

public final class ClientScreenCompat {
   private ClientScreenCompat() {}

   public static void extractBackground(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
      // Screen.extractRenderStateWithTooltipAndSubtitles already extracts the background.
      // Keep shared screen callers compatible without requesting a second blur this frame.
   }
}
