package com.yucareux.tellusminimap.client.compat;

import net.minecraft.client.DeltaTracker;

public final class ClientRenderTimeCompat {
   private ClientRenderTimeCompat() {}

   public static float partialTick(Object source) {
      float value = source instanceof DeltaTracker tracker ? tracker.getGameTimeDeltaPartialTick(false)
         : source instanceof Number number ? number.floatValue() : 0.0F;
      return Float.isFinite(value) ? Math.max(0.0F, Math.min(1.0F, value)) : 0.0F;
   }
}
