package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/** Stable-width place-name strip with frame-time slide + fade instead of tick-stepped geometry. */
public final class LocationLabelRenderer {
   public static final int GAP = 5;
   public static final int BAR_HEIGHT = 17;
   private static final int HORIZONTAL_PADDING = 7;
   private static final float SLIDE_PIXELS = 2.0F;
   private static final long RESULT_COALESCE_NANOS = 220_000_000L;
   private final LocationLabelTransitionState transitionState = new LocationLabelTransitionState();
   private AddressLabel stableLabel = AddressLabel.empty();
   private AddressLabel candidateLabel = AddressLabel.empty();
   private String candidateText = "";
   private long candidateSinceNanos;

   public void extractRenderState(GuiGraphicsExtractor graphics, MinimapBounds bounds, AddressLabel label, float overlayAlpha, float tickDelta) {
      String next = label != null && label.hasAddress() ? label.minimapText() : "";
      if (next.isBlank()) {
         this.transitionState.clear(); this.stableLabel = AddressLabel.empty(); this.candidateLabel = AddressLabel.empty();
         this.candidateText = ""; this.candidateSinceNanos = 0L; return;
      }

      long now = System.nanoTime();
      boolean reducedMotion = ClientMapAnimationState.reducedMotion();
      AddressLabel visibleLabel = this.coalesce(label, next, now, reducedMotion);
      LocationLabelTransitionState.Snapshot snapshot = this.transitionState.update(visibleLabel, now, reducedMotion);
      if (!snapshot.visible()) return;

      Minecraft minecraft = Minecraft.getInstance();
      Font font = minecraft.font;
      int panelWidth = Math.max(54, bounds.width());
      int x = bounds.centerX() - panelWidth / 2;
      int y = bounds.bottom() + GAP;
      float panelAlpha = overlayAlpha * snapshot.panelAlpha();
      MinimapThemeColors colors = MinimapThemeColors.current();

      // The bar never changes width when the place name changes. Only the text moves, preventing
      // integer-width stepping from competing with the map's own motion.
      graphics.fill(x, y, x + panelWidth, y + BAR_HEIGHT,
         TellusMinimapOverlay.withOpacity(colors.labelBackground(), panelAlpha * 0.78F));

      String oldText = fit(font, snapshot.outgoingText(), panelWidth);
      String newText = fit(font, snapshot.targetText(), panelWidth);
      int textY = y + 4;
      float eased = smootherStep(snapshot.progress());
      float oldOffset = reducedMotion ? 0.0F : -SLIDE_PIXELS * eased;
      float newOffset = reducedMotion ? 0.0F : SLIDE_PIXELS * (1.0F - eased);

      if (!oldText.isBlank() && snapshot.outgoingAlpha() > 0.001F) {
         drawCenteredTranslated(graphics, font, oldText, x + panelWidth / 2, textY, oldOffset,
            TellusMinimapOverlay.withOpacity(colors.text(), overlayAlpha * snapshot.outgoingAlpha()));
      }
      if (!newText.isBlank() && snapshot.targetAlpha() > 0.001F) {
         drawCenteredTranslated(graphics, font, newText, x + panelWidth / 2, textY, newOffset,
            TellusMinimapOverlay.withOpacity(colors.text(), overlayAlpha * snapshot.targetAlpha()));
      }
   }

   private AddressLabel coalesce(AddressLabel incoming, String text, long now, boolean reducedMotion) {
      String stableText = this.stableLabel != null && this.stableLabel.hasAddress() ? this.stableLabel.minimapText() : "";
      if (stableText.isBlank() || reducedMotion) {
         this.stableLabel = incoming; this.candidateLabel = AddressLabel.empty(); this.candidateText = ""; this.candidateSinceNanos = 0L;
         return this.stableLabel;
      }
      if (text.equals(stableText)) {
         // Keep fresher provider metadata without replaying an animation when the visible name is unchanged.
         this.stableLabel = incoming; this.candidateLabel = AddressLabel.empty(); this.candidateText = ""; this.candidateSinceNanos = 0L;
         return this.stableLabel;
      }
      if (!text.equals(this.candidateText)) {
         this.candidateText = text; this.candidateLabel = incoming; this.candidateSinceNanos = now;
         return this.stableLabel;
      }
      if (now - this.candidateSinceNanos >= RESULT_COALESCE_NANOS) {
         this.stableLabel = this.candidateLabel; this.candidateLabel = AddressLabel.empty(); this.candidateText = ""; this.candidateSinceNanos = 0L;
      }
      return this.stableLabel;
   }

   private static void drawCenteredTranslated(GuiGraphicsExtractor graphics, Font font, String text, int centerX, int baselineY, float offsetY, int color) {
      graphics.pose().pushMatrix();
      graphics.pose().translate(0.0F, offsetY);
      graphics.centeredText(font, text, centerX, baselineY, color);
      graphics.pose().popMatrix();
   }

   private static String fit(Font font, String text, int maxWidth) {
      if (text == null || text.isBlank()) return "";
      int width = Math.max(1, maxWidth - HORIZONTAL_PADDING * 2);
      if (font.width(text) <= width) return text;
      String ellipsis = "…";
      return font.plainSubstrByWidth(text, Math.max(1, width - font.width(ellipsis))) + ellipsis;
   }

   private static float smootherStep(float value) {
      float t = Mth.clamp(value, 0.0F, 1.0F);
      return t * t * t * (t * (t * 6.0F - 15.0F) + 10.0F);
   }
}
