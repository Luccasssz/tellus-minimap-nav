package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/** Lightweight animated target/death markers; no labels are drawn over the map. */
final class NavigationMarkerRenderer {

   void extractRenderState(
      GuiGraphicsExtractor graphics,
      ClientMapNavigationState.GeoMarker marker,
      int x,
      int y,
      boolean edge,
      float alpha,
      float tickDelta,
      float markerScale
   ) {
      if (marker == null) return;
      double phase = (System.nanoTime() / 1_000_000_000.0 * 0.66) % 1.0;
      float pulse = ClientMapAnimationState.reducedMotion() || edge
         ? 1.0F : 0.78F + 0.22F * (float)Math.sin(phase * Math.PI * 2.0);
      if (marker.kind() == ClientMapNavigationState.Kind.DEATH) {
         this.drawDeath(graphics, x, y, alpha * pulse, markerScale);
      } else {
         this.drawTarget(graphics, x, y, edge, alpha * pulse, markerScale);
      }
   }

   private void drawTarget(GuiGraphicsExtractor graphics, int x, int y, boolean edge, float alpha, float markerScale) {
      MinimapThemeColors colors = MinimapThemeColors.current();
      int outline = TellusMinimapOverlay.withOpacity(0xFF0B1017, alpha);
      int fill = TellusMinimapOverlay.withOpacity(colors.accent(), alpha);
      int center = TellusMinimapOverlay.withOpacity(0xFFFFFFFF, alpha * 0.95F);
      int radius = scaled(markerScale, edge ? 4 : 3, 2);
      this.diamond(graphics, x, y, radius + scaled(markerScale, 1, 1), outline);
      this.diamond(graphics, x, y, radius, fill);
      graphics.fill(x - 1, y - 1, x + 2, y + 2, center);
   }

   private void drawDeath(GuiGraphicsExtractor graphics, int x, int y, float alpha, float markerScale) {
      int outline = TellusMinimapOverlay.withOpacity(0xFF16080A, alpha);
      int fill = TellusMinimapOverlay.withOpacity(0xFFE34B55, alpha);
      int arm = scaled(markerScale, 4, 2);
      int outlineHalf = scaled(markerScale, 2, 1);
      int fillHalf = scaled(markerScale, 1, 1);
      graphics.fill(x - arm - 1, y - outlineHalf, x + arm + 2, y + outlineHalf + 1, outline);
      graphics.fill(x - outlineHalf, y - arm - 1, x + outlineHalf + 1, y + arm + 2, outline);
      graphics.fill(x - arm, y - fillHalf, x + arm + 1, y + fillHalf + 1, fill);
      graphics.fill(x - fillHalf, y - arm, x + fillHalf + 1, y + arm + 1, fill);
   }

   private static int scaled(float scale, int value, int minimum) {
      return Math.max(minimum, Math.round(value * Mth.clamp(scale, 0.35F, 1.25F)));
   }

   private void diamond(GuiGraphicsExtractor graphics, int centerX, int centerY, int radius, int color) {
      for (int dy = -radius; dy <= radius; dy++) {
         int half = radius - Math.abs(dy);
         graphics.fill(centerX - half, centerY + dy, centerX + half + 1, centerY + dy + 1, color);
      }
   }
}
