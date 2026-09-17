package com.yucareux.tellusminimap.world.data.source;

import java.io.IOException;

/** Shared client-process limiter for the public Nominatim service. */
final class NominatimRequestLimiter {
   private static final Object LOCK = new Object();
   private static final long MIN_INTERVAL_NANOS = 1_100_000_000L;
   private static long nextPermitNanos;

   private NominatimRequestLimiter() {}

   static void awaitPermit() throws IOException {
      while (true) {
         long waitNanos;
         synchronized (LOCK) {
            long now = System.nanoTime();
            waitNanos = nextPermitNanos - now;
            if (waitNanos <= 0L) {
               nextPermitNanos = now + MIN_INTERVAL_NANOS;
               return;
            }
         }

         try {
            long millis = Math.max(1L, waitNanos / 1_000_000L);
            int nanos = (int)Math.max(0L, waitNanos - millis * 1_000_000L);
            if (nanos > 999_999) nanos = 999_999;
            Thread.sleep(millis, nanos);
         } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new GeocoderException(GeocoderException.Reason.CANCELLED, 0, "Nominatim request interrupted", interrupted);
         }
      }
   }
}
