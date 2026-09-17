package com.yucareux.tellusminimap.client.map;


/** Shared presentation-motion preference. */
public final class ClientMapAnimationState {
   private static volatile boolean reducedMotion = Boolean.getBoolean("tellusminimap.ui.reducedMotion");
   private ClientMapAnimationState() {}
   public static boolean reducedMotion() { return reducedMotion; }
   public static boolean animationsEnabled() { return !reducedMotion; }
   public static boolean tileFadeEnabled() { return !reducedMotion; }
   public static void setReducedMotion(boolean value) { reducedMotion = value; }
}
