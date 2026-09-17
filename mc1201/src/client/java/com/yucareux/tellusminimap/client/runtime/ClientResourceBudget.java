package com.yucareux.tellusminimap.client.runtime;

import java.util.Locale;

/** Heap-aware defaults for map tiles and encyclopedia images. Explicit JVM properties still win. */
public final class ClientResourceBudget {
   private static final Budget CURRENT = select();
   private ClientResourceBudget() {}

   public static Budget current() { return CURRENT; }

   private static Budget select() {
      String requested = System.getProperty("tellusminimap.memoryProfile", "auto").trim().toLowerCase(Locale.ROOT);
      return switch (requested) {
         case "low" -> low();
         case "balanced", "medium" -> balanced();
         case "high" -> high();
         default -> {
            long maxMiB = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
            if (maxMiB <= 3072L) yield low();
            if (maxMiB <= 6144L) yield balanced();
            yield high();
         }
      };
   }

   private static Budget low() { return new Budget("low", 256, 64, 96, 8L * 1024L * 1024L, 384, 12_000_000L); }
   private static Budget balanced() { return new Budget("balanced", 768, 160, 224, 20L * 1024L * 1024L, 576, 24_000_000L); }
   private static Budget high() { return new Budget("high", 1280, 256, 384, 32L * 1024L * 1024L, 768, 32_000_000L); }

   public record Budget(
      String profile, int maxTiles, int tileCpuMiB, int tileGpuMiB,
      long mediaByteCacheBytes, int imageTargetDimension, long maxDecodedImagePixels
   ) {}
}
