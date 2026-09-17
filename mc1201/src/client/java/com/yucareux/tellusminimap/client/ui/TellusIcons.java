package com.yucareux.tellusminimap.client.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.yucareux.tellusminimap.TellusMinimap;
import java.util.Objects;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * Texture-backed Tellus icon set.
 *
 * <p>Phase49 replaces the old 12px procedural glyphs with one antialiased outline atlas. The
 * source artwork is bundled with the mod, so icons remain deterministic and resource-pack-safe,
 * while every glyph now shares one optical grid, stroke weight and hit-box convention.</p>
 */
public final class TellusIcons {
   private static final int CELL = 16;
   private static final int ATLAS_WIDTH = 320;
   private static final int ATLAS_HEIGHT = 16;
   private static final ResourceLocation ATLAS = Objects.requireNonNull(
      TellusMinimap.id("textures/gui/icons.png"), "Tellus icon atlas"
   );

   public enum Glyph {
      SEARCH(0), SETTINGS(1), LOCATION(2), CLOSE(3), INFO(4), TELEPORT(5), LAYERS(6), MINUS(7), PLUS(8),
      CHEVRON_LEFT(9), CHEVRON_RIGHT(10), WARNING(11), RETRY(12), COMPASS(13), TARGET(14), BOOK(15),
      NETWORK(16), DATABASE(17), HELP(18), CHECK(19);

      private final int atlasIndex;
      Glyph(int atlasIndex) { this.atlasIndex = atlasIndex; }
      int u() { return this.atlasIndex * CELL; }
   }

   private TellusIcons() {}

   /** Draw a standard 12px icon. */
   public static void draw(GuiGraphics graphics, Glyph glyph, int x, int y, int color) {
      draw(graphics, glyph, x, y, 12, color);
   }

   /** Draw a tinted atlas glyph at an arbitrary UI size. */
   public static void draw(GuiGraphics graphics, Glyph glyph, int x, int y, int size, int color) {
      if (graphics == null || glyph == null || size <= 0) return;
      float alpha = ((color >>> 24) & 0xFF) / 255.0F;
      float red = ((color >>> 16) & 0xFF) / 255.0F;
      float green = ((color >>> 8) & 0xFF) / 255.0F;
      float blue = (color & 0xFF) / 255.0F;
      RenderSystem.enableBlend();
      RenderSystem.defaultBlendFunc();
      RenderSystem.setShaderColor(red, green, blue, alpha);
      try {
         graphics.blit(ATLAS, x, y, size, size, (float)glyph.u(), 0.0F, CELL, CELL, ATLAS_WIDTH, ATLAS_HEIGHT);
      } finally {
         RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
         RenderSystem.disableBlend();
      }
   }
}
