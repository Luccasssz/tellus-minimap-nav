package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.TellusMinimap;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

/** Lightweight runtime discovery; no video decoder is linked into the core jar. */
public final class TellusVideoBackends {
   private static volatile List<TellusVideoBackend> cached;

   private TellusVideoBackends() {}

   public static TellusVideoBackend firstAvailable() { return firstAvailable(null); }

   public static TellusVideoBackend firstAvailable(GeoVideo video) {
      for (TellusVideoBackend backend : all()) {
         try {
            if (backend.available() && (video == null || backend.supports(video))) return backend;
         } catch (RuntimeException error) {
            TellusMinimap.LOGGER.debug("Video backend {} availability check failed: {}", safeId(backend), error.getMessage());
         }
      }
      return null;
   }

   public static List<TellusVideoBackend> all() {
      List<TellusVideoBackend> value = cached;
      if (value != null) return value;
      synchronized (TellusVideoBackends.class) {
         if (cached != null) return cached;
         ArrayList<TellusVideoBackend> loaded = new ArrayList<>();
         try {
            ServiceLoader.load(TellusVideoBackend.class, TellusVideoBackend.class.getClassLoader()).forEach(loaded::add);
         } catch (RuntimeException | Error error) {
            TellusMinimap.LOGGER.warn("Unable to discover optional Tellus video runtimes", error);
         }
         cached = List.copyOf(loaded);
         return cached;
      }
   }

   /** Useful after installing/reloading a development runtime without restarting the JVM. */
   public static synchronized void refresh() { cached = null; }

   private static String safeId(TellusVideoBackend backend) {
      try { return backend == null ? "unknown" : backend.id(); }
      catch (RuntimeException ignored) { return "unknown"; }
   }
}
