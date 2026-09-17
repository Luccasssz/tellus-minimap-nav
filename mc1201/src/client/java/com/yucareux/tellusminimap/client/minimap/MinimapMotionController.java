package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import net.minecraft.util.Mth;

/** Smooth, deterministic HUD motion without exposing another animation setting. */
final class MinimapMotionController {
   private float alpha;
   private float scale = 0.94F;
   private double x;
   private double y;
   private double width;
   private double height;
   private double velocityX;
   private double velocityY;
   private double velocityWidth;
   private double velocityHeight;
   private boolean initialized;
   private boolean relocating;
   private MinimapBounds pendingTarget;
   private long lastUpdateNanos;

   MinimapBounds update(MinimapBounds target, boolean visible, float tickDelta) {
      if (ClientMapAnimationState.reducedMotion()) {
         this.snap(target);
         this.alpha = visible ? 1.0F : 0.0F;
         this.scale = 1.0F;
         this.initialized = true;
         this.relocating = false;
         this.pendingTarget = null;
         this.lastUpdateNanos = System.nanoTime();
         return target;
      }
      long now = System.nanoTime();
      double frame = this.lastUpdateNanos == 0L ? 1.0 : (now - this.lastUpdateNanos) / 1_000_000_000.0 * 60.0;
      this.lastUpdateNanos = now;
      frame = Math.max(0.05, Math.min(3.0, frame));
      if (!this.initialized) {
         this.snap(target);
         this.alpha = visible ? 1.0F : 0.0F;
         this.scale = visible ? 1.0F : 0.94F;
         this.initialized = true;
      }

      double distance = Math.hypot(target.x() - this.x, target.y() - this.y);
      double relocationThreshold = Math.max(80.0, Math.max(target.width(), target.height()) * 0.82);
      if (distance > relocationThreshold && !this.relocating) {
         this.relocating = true;
         this.pendingTarget = target;
      } else if (this.relocating) {
         this.pendingTarget = target;
      }

      float targetAlpha = visible && !this.relocating ? 1.0F : 0.0F;
      float fadeFactor = 1.0F - (float)Math.pow(targetAlpha > this.alpha ? 0.50 : 0.62, frame);
      this.alpha += (targetAlpha - this.alpha) * fadeFactor;

      float targetScale = visible && !this.relocating ? 1.0F : 0.94F;
      float scaleFactor = 1.0F - (float)Math.pow(0.54, frame);
      this.scale += (targetScale - this.scale) * scaleFactor;

      if (this.relocating && this.alpha < 0.045F && this.pendingTarget != null) {
         this.snap(this.pendingTarget);
         this.relocating = false;
         this.pendingTarget = null;
      }

      if (!this.relocating) {
         // A damped spring makes resize/anchor changes fluid while settling quickly enough that the
         // map remains readable. Position and size share the same deterministic integration.
         this.x = spring(this.x, target.x(), frame, Axis.X, this);
         this.y = spring(this.y, target.y(), frame, Axis.Y, this);
         this.width = spring(this.width, target.width(), frame, Axis.WIDTH, this);
         this.height = spring(this.height, target.height(), frame, Axis.HEIGHT, this);
      }

      return new MinimapBounds(
         Mth.floor(this.x + 0.5), Mth.floor(this.y + 0.5),
         Math.max(1, Mth.floor(this.width + 0.5)), Math.max(1, Mth.floor(this.height + 0.5))
      );
   }

   private void snap(MinimapBounds target) {
      this.x = target.x();
      this.y = target.y();
      this.width = target.width();
      this.height = target.height();
      this.velocityX = 0.0;
      this.velocityY = 0.0;
      this.velocityWidth = 0.0;
      this.velocityHeight = 0.0;
   }

   private static double spring(double value, double target, double frame, Axis axis, MinimapMotionController motion) {
      double velocity = axis.velocity(motion);
      double acceleration = (target - value) * 0.19;
      velocity = (velocity + acceleration * frame) * Math.pow(0.60, frame);
      value += velocity * frame;
      if (Math.abs(target - value) < 0.015 && Math.abs(velocity) < 0.015) {
         value = target;
         velocity = 0.0;
      }
      axis.velocity(motion, velocity);
      return value;
   }

   void reset() {
      this.alpha = 0.0F;
      this.scale = 0.94F;
      this.initialized = false;
      this.relocating = false;
      this.pendingTarget = null;
      this.velocityX = 0.0;
      this.velocityY = 0.0;
      this.velocityWidth = 0.0;
      this.velocityHeight = 0.0;
      this.lastUpdateNanos = 0L;
   }

   float alpha() { return Mth.clamp(this.alpha, 0.0F, 1.0F); }
   float scale() { return Mth.clamp(this.scale, 0.90F, 1.0F); }
   boolean visibleEnough() { return this.alpha > 0.012F; }

   private enum Axis {
      X {
         double velocity(MinimapMotionController motion) { return motion.velocityX; }
         void velocity(MinimapMotionController motion, double value) { motion.velocityX = value; }
      },
      Y {
         double velocity(MinimapMotionController motion) { return motion.velocityY; }
         void velocity(MinimapMotionController motion, double value) { motion.velocityY = value; }
      },
      WIDTH {
         double velocity(MinimapMotionController motion) { return motion.velocityWidth; }
         void velocity(MinimapMotionController motion, double value) { motion.velocityWidth = value; }
      },
      HEIGHT {
         double velocity(MinimapMotionController motion) { return motion.velocityHeight; }
         void velocity(MinimapMotionController motion, double value) { motion.velocityHeight = value; }
      };

      abstract double velocity(MinimapMotionController motion);
      abstract void velocity(MinimapMotionController motion, double value);
   }
}
