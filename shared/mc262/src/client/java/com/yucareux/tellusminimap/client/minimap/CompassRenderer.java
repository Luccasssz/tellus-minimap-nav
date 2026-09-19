package com.yucareux.tellusminimap.client.minimap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Compact north marker. Player heading is shown by the avatar pointer, not a duplicate cross. */
public final class CompassRenderer {
   public void extractRenderState(GuiGraphicsExtractor graphics, MinimapBounds bounds, float yaw, float alpha) {
      Minecraft minecraft = Minecraft.getInstance();
      Font font = minecraft.font;
      MinimapThemeColors colors = MinimapThemeColors.current();
      int text = TellusMinimapOverlay.withOpacity(colors.text(), alpha);
      int shadow = TellusMinimapOverlay.withOpacity(colors.textShadow(), alpha);
      int pill = TellusMinimapOverlay.withOpacity(colors.labelBackground(), alpha * 0.82F);
      int centerX = bounds.centerX();
      int top = bounds.y() + 5;
      graphics.fill(centerX - 7, top - 2, centerX + 8, top + font.lineHeight + 1, pill);
      graphics.text(font, "N", centerX - font.width("N") / 2 + 1, top + 1, shadow, false);
      graphics.text(font, "N", centerX - font.width("N") / 2, top, text, false);
   }
}
