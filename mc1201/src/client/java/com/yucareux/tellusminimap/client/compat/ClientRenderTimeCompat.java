package com.yucareux.tellusminimap.client.compat;

import java.lang.reflect.Method;

/** Normalizes Fabric/Forge render-tick objects across 1.20.1 and 1.21.1 without leaking loader APIs. */
public final class ClientRenderTimeCompat {
   private ClientRenderTimeCompat() {}

   public static float partialTick(Object tickSource) {
      if (tickSource instanceof Number number) return clamp(number.floatValue());
      if (tickSource == null) return 0.0F;
      for (String name : new String[] {"getGameTimeDeltaPartialTick", "getGameTimeDeltaTicks", "getTickDelta"}) {
         Float withBoolean = invokeFloat(tickSource, name, boolean.class, false);
         if (withBoolean != null) return clamp(withBoolean);
         Float plain = invokeFloat(tickSource, name);
         if (plain != null) return clamp(plain);
      }
      return 0.0F;
   }

   private static Float invokeFloat(Object target, String name, Class<?> argType, Object arg) {
      try {
         Method method = target.getClass().getMethod(name, argType);
         Object value = method.invoke(target, arg);
         return value instanceof Number number ? number.floatValue() : null;
      } catch (ReflectiveOperationException | RuntimeException ignored) {
         return null;
      }
   }

   private static Float invokeFloat(Object target, String name) {
      try {
         Method method = target.getClass().getMethod(name);
         Object value = method.invoke(target);
         return value instanceof Number number ? number.floatValue() : null;
      } catch (ReflectiveOperationException | RuntimeException ignored) {
         return null;
      }
   }

   private static float clamp(float value) {
      if (!Float.isFinite(value)) return 0.0F;
      return Math.max(0.0F, Math.min(1.0F, value));
   }
}
