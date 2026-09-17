package com.yucareux.tellusminimap.client.ui;

import net.minecraft.util.Mth;

/** Frame-rate independent motion helpers used by all refined Tellus UI surfaces. */
public final class TellusMotion {
   public static final float HOVER_SPEED = 22.0F;
   public static final float POPUP_SPEED = 18.0F;
   public static final float PANEL_SPEED = 13.0F;
   public static final float LOADING_SPEED = 15.0F;

   public static final long LOADING_REVEAL_DELAY_NANOS = 120_000_000L;
   public static final long LOADING_MIN_VISIBLE_NANOS = 320_000_000L;

   private TellusMotion() {}

   /** Exponential chase. Unlike a fixed step this has nearly identical feel at 30/60/144 FPS. */
   public static float chase(float current, float target, float speed, float dtSeconds) {
      if (!Float.isFinite(current)) current = target;
      if (!Float.isFinite(target)) return current;
      float dt = Mth.clamp(dtSeconds, 0.0F, 0.10F);
      if (dt <= 0.0F || Math.abs(target - current) < 0.0001F) return target;
      double factor = 1.0 - Math.exp(-Math.max(0.01F, speed) * dt);
      float next = (float)(current + (target - current) * factor);
      return Math.abs(target - next) < 0.0005F ? target : next;
   }

   public static float easeOutBack(float value) {
      float t = Mth.clamp(value, 0.0F, 1.0F);
      float c1 = 1.70158F;
      float c3 = c1 + 1.0F;
      float u = t - 1.0F;
      return 1.0F + c3 * u * u * u + c1 * u * u;
   }

   public static final class AnimatedFloat {
      private float value;
      private float target;
      private final float speed;

      public AnimatedFloat(float initialValue, float speed) {
         this.value = initialValue;
         this.target = initialValue;
         this.speed = Math.max(0.01F, speed);
      }

      public float value() { return this.value; }
      public float target() { return this.target; }
      public void target(float next) { this.target = next; }
      public void snap(float next) { this.value = next; this.target = next; }
      public float update(float dtSeconds) {
         this.value = chase(this.value, this.target, this.speed, dtSeconds);
         return this.value;
      }
   }
}
