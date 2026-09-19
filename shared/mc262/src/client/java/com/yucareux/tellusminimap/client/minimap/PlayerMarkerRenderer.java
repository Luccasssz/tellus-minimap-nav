package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.compat.ModernDraw;

import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;

import com.mojang.math.Axis;
import com.yucareux.tellusminimap.client.compat.ClientSkinCompat;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

/** Player skin head with a separate, clearly visible heading pointer. */
public final class PlayerMarkerRenderer {
   private final Map<UUID, Float> smoothedYaw = new HashMap<>();
   private final Map<UUID, Float> smoothedX = new HashMap<>();
   private final Map<UUID, Float> smoothedY = new HashMap<>();
   private final Map<UUID, Float> presence = new HashMap<>();
   private final Set<UUID> frameSeen = new HashSet<>();
   private long lastFrameNanos;
   private float frameUnits = 1.0F;

   /** Call once before rendering all player markers for a HUD frame. */
   public void beginFrame() {
      this.frameSeen.clear();
      long now = System.nanoTime();
      double frame = this.lastFrameNanos == 0L ? 1.0 : (now - this.lastFrameNanos) / 1_000_000_000.0 * 60.0;
      this.lastFrameNanos = now;
      this.frameUnits = (float)Math.max(0.05, Math.min(3.0, frame));
   }

   public void renderCenter(
      GuiGraphicsExtractor graphics, MinimapBounds bounds, AbstractClientPlayer player, float alpha, float markerScale
   ) {
      if (player == null) return;
      this.extractRenderState(graphics, player.getUUID(), ClientSkinCompat.forPlayer(player, player.getUUID()), player.getYRot(),
         bounds.centerX(), bounds.centerY(), true, alpha, false, markerScale);
   }

   public void renderRemote(
      GuiGraphicsExtractor graphics,
      UUID uuid,
      String name,
      float yaw,
      int targetX,
      int targetY,
      boolean edge,
      float alpha,
      float markerScale
   ) {
      Identifier skin = this.resolveSkin(uuid, name);
      float x = this.smooth(this.smoothedX, uuid, targetX, edge ? 0.40F : 0.28F);
      float y = this.smooth(this.smoothedY, uuid, targetY, edge ? 0.40F : 0.28F);
      this.extractRenderState(graphics, uuid, skin, yaw, Math.round(x), Math.round(y), false, alpha, edge, markerScale);
   }

   private void extractRenderState(
      GuiGraphicsExtractor graphics,
      UUID uuid,
      Identifier skin,
      float yaw,
      int x,
      int y,
      boolean self,
      float overlayAlpha,
      boolean edge,
      float markerScale
   ) {
      this.frameSeen.add(uuid);
      MinimapThemeColors colors = MinimapThemeColors.current();
      float smoothed = this.smoothYaw(uuid, yaw);
      // The local player's avatar is part of the minimap itself and must use the exact same
      // visibility timeline as the map. Remote members retain their independent join fade.
      float fade;
      if (self) {
         fade = 1.0F;
         this.presence.put(uuid, 1.0F);
      } else if (ClientMapAnimationState.reducedMotion()) {
         fade = 1.0F;
         this.presence.put(uuid, 1.0F);
      } else {
         float previousPresence = this.presence.getOrDefault(uuid, 0.0F);
         fade = previousPresence + (1.0F - previousPresence) * effectiveFactor(0.22F, this.frameUnits);
         this.presence.put(uuid, Math.min(1.0F, fade));
      }
      float alpha = overlayAlpha * fade * (edge ? 0.92F : 1.0F);
      int pointerColor = self ? colors.selfArrow() : colors.otherArrow();
      this.drawDirectionPointer(graphics, x, y, smoothed, pointerColor, alpha, markerScale);
      this.drawAvatar(graphics, skin, x, y, self, colors, alpha, markerScale);
   }

   private Identifier resolveSkin(UUID uuid, String name) {
      return ClientSkinCompat.forUuid(uuid, name);
   }

   private float smoothYaw(UUID uuid, float target) {
      if (ClientMapAnimationState.reducedMotion()) { this.smoothedYaw.put(uuid, target); return target; }
      float previous = this.smoothedYaw.getOrDefault(uuid, target);
      float result = Mth.rotLerp(effectiveFactor(0.34F, this.frameUnits), previous, target);
      this.smoothedYaw.put(uuid, result);
      return result;
   }

   private float smooth(Map<UUID, Float> values, UUID uuid, float target, float factor) {
      if (ClientMapAnimationState.reducedMotion()) { values.put(uuid, target); return target; }
      float previous = values.getOrDefault(uuid, target);
      float result = previous + (target - previous) * effectiveFactor(factor, this.frameUnits);
      values.put(uuid, result);
      return result;
   }

   private static float effectiveFactor(float baseFactor, float frameUnits) {
      float safe = Mth.clamp(baseFactor, 0.0F, 1.0F);
      return 1.0F - (float)Math.pow(1.0F - safe, frameUnits);
   }

   private void drawDirectionPointer(
      GuiGraphicsExtractor graphics,
      int centerX,
      int centerY,
      float yawDegrees,
      int color,
      float alpha,
      float markerScale
   ) {
      // All player markers use the same geometry. Identity is communicated by the frame colour,
      // not by changing the avatar size. Draw the heading in local marker coordinates and rotate
      // the whole shape once; this avoids the asymmetric integer rounding produced by rotating
      // each triangle vertex independently.
      int avatarOuter = scaled(markerScale, 12, 8);
      int avatarRadius = (avatarOuter + 1) / 2;
      int gap = scaled(markerScale, 2, 1);
      int length = scaled(markerScale, 7, 4);
      int halfWidth = scaled(markerScale, 3, 2);
      int outlineWidth = 1;
      int baseY = avatarRadius + gap;
      int outline = TellusMinimapOverlay.withOpacity(0xFF0C1118, alpha * 0.95F);
      int fill = TellusMinimapOverlay.withOpacity(color, alpha);

      graphics.pose().pushMatrix();
      graphics.pose().translate(centerX, centerY);
      graphics.pose().rotate((float)Math.toRadians(yawDegrees));
      try {
         this.drawSymmetricPointer(graphics, baseY, length, halfWidth + outlineWidth, outline);
         if (length > 2) {
            this.drawSymmetricPointer(graphics, baseY + 1, length - 2, halfWidth, fill);
         } else {
            this.drawSymmetricPointer(graphics, baseY, length, Math.max(1, halfWidth - 1), fill);
         }
      } finally {
         graphics.pose().popMatrix();
      }
   }

   /** Draws an isosceles pointer facing local +Y. Pose rotation supplies the heading. */
   private void drawSymmetricPointer(GuiGraphicsExtractor graphics, int baseY, int length, int halfWidth, int color) {
      int safeLength = Math.max(1, length);
      int safeHalfWidth = Math.max(1, halfWidth);
      for (int row = 0; row <= safeLength; row++) {
         float remaining = 1.0F - row / (float)safeLength;
         int rowHalfWidth = Math.max(0, Math.round(safeHalfWidth * remaining));
         int y = baseY + row;
         graphics.fill(-rowHalfWidth, y, rowHalfWidth + 1, y + 1, color);
      }
   }

   private void drawAvatar(
      GuiGraphicsExtractor graphics,
      Identifier skin,
      int centerX,
      int centerY,
      boolean self,
      MinimapThemeColors colors,
      float alpha,
      float markerScale
   ) {
      int outer = scaled(markerScale, 12, 8);
      int head = scaled(markerScale, 8, 6);
      int outerX = centerX - outer / 2;
      int outerY = centerY - outer / 2;
      int shadow = TellusMinimapOverlay.withOpacity(colors.shadow(), alpha * 0.80F);
      int frame = TellusMinimapOverlay.withOpacity(self ? colors.accent() : colors.border(), alpha);
      int inner = TellusMinimapOverlay.withOpacity(0xFFF5F7FA, alpha * 0.95F);
      this.roundedSquare(graphics, outerX + 2, outerY + 3, outer, shadow);
      this.roundedSquare(graphics, outerX, outerY, outer, frame);
      this.roundedSquare(graphics, outerX + 2, outerY + 2, outer - 4, inner);
      int headX = centerX - head / 2;
      int headY = centerY - head / 2;


         ModernDraw.blit(graphics, skin, headX, headY, head, head, 8.0F, 8.0F, 8, 8, 64, 64, ModernDraw.alpha(alpha));
         ModernDraw.blit(graphics, skin, headX, headY, head, head, 40.0F, 8.0F, 8, 8, 64, 64, ModernDraw.alpha(alpha));

   }

   private static int scaled(float scale, int value, int minimum) {
      return Math.max(minimum, Math.round(value * Mth.clamp(scale, 0.35F, 1.25F)));
   }

   private void roundedSquare(GuiGraphicsExtractor graphics, int x, int y, int size, int color) {
      if (size <= 2) {
         graphics.fill(x, y, x + size, y + size, color);
         return;
      }
      graphics.fill(x + 2, y, x + size - 2, y + size, color);
      graphics.fill(x, y + 2, x + size, y + size - 2, color);
      graphics.fill(x + 1, y + 1, x + size - 1, y + size - 1, color);
   }

   /** Drop interpolation state for markers that were not selected for this frame. */
   public void endFrame() {
      Iterator<UUID> iterator = this.smoothedYaw.keySet().iterator();
      while (iterator.hasNext()) {
         UUID id = iterator.next();
         if (!this.frameSeen.contains(id)) {
            iterator.remove();
            this.smoothedX.remove(id);
            this.smoothedY.remove(id);
            this.presence.remove(id);
         }
      }
   }
}
