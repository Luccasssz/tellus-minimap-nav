package com.yucareux.tellusminimap.client.ui;

import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Shared visual language for Tellus screens: quiet surfaces, spacing-first grouping, minimal borders. */
public final class TellusUi {
   public static final int BACKGROUND = 0xFF101318;
   public static final int PANEL = 0xF2181C21;
   public static final int PANEL_SOLID = 0xFF181C21;
   public static final int PANEL_GLASS = 0xEE181C21;
   public static final int SURFACE = 0xFF20252B;
   public static final int SURFACE_SOFT = 0xF020252B;
   public static final int SURFACE_HOVER = 0xFF272D34;
   public static final int SURFACE_PRESSED = 0xFF2D343D;
   public static final int DIVIDER = 0xFF30363D;
   public static final int BORDER = 0xFF39414A;
   public static final int BORDER_SOFT = 0x6E7B8794;
   public static final int SHADOW = 0x70000000;
   public static final int TEXT = 0xFFF2F4F6;
   public static final int SECONDARY = 0xFFA7B0BA;
   public static final int MUTED = 0xFF737E89;
   public static final int ACCENT = 0xFF8AB4F8;
   public static final int ACCENT_SOFT = 0x4D8AB4F8;
   public static final int ACCENT_SURFACE = 0xFF24364D;
   public static final int WARNING = 0xFFE6B566;
   public static final int ERROR = 0xFFF28B82;
   public static final int SUCCESS = 0xFF81C995;
   public static final int OVERLAY = 0xE814171B;

   private TellusUi() {}

   public static void fillBackground(GuiGraphicsExtractor graphics, int width, int height) {
      graphics.fill(0, 0, width, height, BACKGROUND);
   }

   public static void panel(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
      graphics.fill(x, y, x + width, y + height, PANEL);
   }

   public static void solidPanel(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
      graphics.fill(x, y, x + width, y + height, PANEL_SOLID);
   }

   public static void surface(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
      graphics.fill(x, y, x + width, y + height, SURFACE);
   }

   public static void divider(GuiGraphicsExtractor graphics, int x, int y, int width) {
      graphics.fill(x, y, x + width, y + 1, DIVIDER);
   }

   public static void sectionLabel(GuiGraphicsExtractor graphics, Font font, Component label, int x, int y) {
      graphics.text(font, label, x, y, MUTED, false);
   }

   /** Pixel-aligned small-radius rectangle. Deliberately not anti-aliased to retain Minecraft character. */
   public static void roundedRect(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int radius, int color) {
      if (width <= 0 || height <= 0) return;
      int r = Mth.clamp(radius, 0, Math.min(width, height) / 2);
      if (r <= 0) {
         graphics.fill(x, y, x + width, y + height, color);
         return;
      }
      graphics.fill(x + r, y, x + width - r, y + height, color);
      graphics.fill(x, y + r, x + width, y + height - r, color);
      if (r >= 2) {
         graphics.fill(x + 1, y + 1, x + r, y + r, color);
         graphics.fill(x + width - r, y + 1, x + width - 1, y + r, color);
         graphics.fill(x + 1, y + height - r, x + r, y + height - 1, color);
         graphics.fill(x + width - r, y + height - r, x + width - 1, y + height - 1, color);
      }
   }

   /** Quiet two-step elevation; cheaper and more compatible than framebuffer blur. */
   public static void elevatedCard(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int fill, float opacity) {
      float a = Mth.clamp(opacity, 0.0F, 1.0F);
      roundedRect(graphics, x + 2, y + 3, width, height, TellusMetrics.CORNER_MEDIUM, alpha(0x52000000, a));
      roundedRect(graphics, x + 1, y + 1, width, height, TellusMetrics.CORNER_MEDIUM, alpha(0x26000000, a));
      roundedRect(graphics, x, y, width, height, TellusMetrics.CORNER_MEDIUM, alpha(fill, a));
      // A low-contrast top highlight creates separation without boxing the entire surface.
      graphics.fill(x + 3, y, x + width - 3, y + 1, alpha(0x18FFFFFF, a));
   }

   public static void focusRing(GuiGraphicsExtractor graphics, int x, int y, int width, int height, float opacity) {
      if (opacity <= 0.01F) return;
      int c = alpha(ACCENT, opacity * 0.9F);
      graphics.fill(x + 2, y, x + width - 2, y + 1, c);
      graphics.fill(x + 2, y + height - 1, x + width - 2, y + height, c);
      graphics.fill(x, y + 2, x + 1, y + height - 2, c);
      graphics.fill(x + width - 1, y + 2, x + width, y + height - 2, c);
   }

   /** Apply an additional 0..1 opacity factor while preserving the source RGB. */
   public static int alpha(int argb, float opacity) {
      int baseAlpha = argb >>> 24;
      int nextAlpha = Mth.clamp(Math.round(baseAlpha * Mth.clamp(opacity, 0.0F, 1.0F)), 0, 255);
      return (nextAlpha << 24) | (argb & 0x00FFFFFF);
   }

   /** Stable, low-cost skeleton bar used while online data is resolving. */
   public static void skeletonBar(GuiGraphicsExtractor graphics, int x, int y, int width, int height, float opacity) {
      if (width <= 0 || height <= 0 || opacity <= 0.0F) return;
      int base = alpha(0xFF30363D, opacity * 0.72F);
      roundedRect(graphics, x, y, width, height, Math.min(2, height / 2), base);
      if (ClientMapAnimationState.reducedMotion()) return;
      int sheen = alpha(0xFF46515C, opacity * 0.50F);
      long cycle = 1500L;
      float phase = (System.currentTimeMillis() % cycle) / (float)cycle;
      int sweepWidth = Math.max(8, width / 5);
      int sweepX = x - sweepWidth + Math.round((width + sweepWidth * 2) * phase);
      int left = Math.max(x, sweepX);
      int right = Math.min(x + width, sweepX + sweepWidth);
      if (right > left) graphics.fill(left, y, right, y + height, sheen);
   }

   /** Tiny activity indicator; reduced-motion mode substitutes a stable three-dot presence cue. */
   public static void spinner(GuiGraphicsExtractor graphics, int centerX, int centerY, int radius, int color, float opacity) {
      int r = Math.max(2, radius);
      if (ClientMapAnimationState.reducedMotion()) {
         int c = alpha(color, opacity * 0.78F);
         graphics.fill(centerX - 5, centerY, centerX - 3, centerY + 2, c);
         graphics.fill(centerX - 1, centerY, centerX + 1, centerY + 2, c);
         graphics.fill(centerX + 3, centerY, centerX + 5, centerY + 2, c);
         return;
      }
      int active = (int)((System.currentTimeMillis() / 100L) % 8L);
      int[][] points = {
         {0, -r}, {r - 1, -r + 1}, {r, 0}, {r - 1, r - 1},
         {0, r}, {-r + 1, r - 1}, {-r, 0}, {-r + 1, -r + 1}
      };
      for (int i = 0; i < points.length; i++) {
         int distance = Math.floorMod(active - i, 8);
         float strength = distance == 0 ? 0.95F : distance == 1 ? 0.66F : distance == 2 ? 0.42F : 0.20F;
         int drawColor = alpha(color, opacity * strength);
         int px = centerX + points[i][0];
         int py = centerY + points[i][1];
         graphics.fill(px, py, px + 2, py + 2, drawColor);
      }
   }

   public static float easeOutCubic(float value) {
      float t = Mth.clamp(value, 0.0F, 1.0F);
      float inv = 1.0F - t;
      return 1.0F - inv * inv * inv;
   }

   public static float smootherStep(float value) {
      float t = Mth.clamp(value, 0.0F, 1.0F);
      return t * t * t * (t * (t * 6.0F - 15.0F) + 10.0F);
   }
}
