package com.yucareux.tellusminimap.client.player;

import com.yucareux.tellusminimap.common.player.PlayerWirePosition;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Current server snapshot plus a tiny extension hook for future group/team integrations. */
public final class ClientPlayerPositionState {
   private static final Object SERVER_LOCK = new Object();
   private static final LinkedHashMap<UUID, PlayerMarkerProvider.PlayerMarker> SERVER_BY_ID = new LinkedHashMap<>();
   private static volatile List<PlayerMarkerProvider.PlayerMarker> serverSnapshot = List.of();
   private static final CopyOnWriteArrayList<PlayerMarkerProvider> PROVIDERS = new CopyOnWriteArrayList<>();

   private ClientPlayerPositionState() {}

   public static void update(PlayerPositionsUpdate payload) {
      if (payload == null) { clear(); return; }
      synchronized (SERVER_LOCK) {
         if (payload.full()) SERVER_BY_ID.clear();
         for (UUID removed : payload.removed()) SERVER_BY_ID.remove(removed);
         for (PlayerWirePosition p : payload.players()) {
            SERVER_BY_ID.put(p.uuid(), new PlayerMarkerProvider.PlayerMarker(p.uuid(), p.name(), p.latitude(), p.longitude(), p.yaw()));
         }
         serverSnapshot = List.copyOf(SERVER_BY_ID.values());
      }
   }

   public static List<PlayerMarkerProvider.PlayerMarker> markers() {
      if (PROVIDERS.isEmpty()) return serverSnapshot;
      Map<UUID, PlayerMarkerProvider.PlayerMarker> merged = new LinkedHashMap<>();
      for (PlayerMarkerProvider.PlayerMarker marker : serverSnapshot) {
         if (marker != null && marker.uuid() != null) merged.put(marker.uuid(), marker);
      }
      for (PlayerMarkerProvider provider : PROVIDERS) {
         try {
            if (provider == null) continue;
            Collection<PlayerMarkerProvider.PlayerMarker> provided = provider.markers();
            if (provided == null) continue;
            for (PlayerMarkerProvider.PlayerMarker marker : provided) {
               if (marker != null && marker.uuid() != null && Double.isFinite(marker.latitude()) && Double.isFinite(marker.longitude())) {
                  merged.put(marker.uuid(), marker);
               }
            }
         } catch (RuntimeException ignored) {}
      }
      return List.copyOf(merged.values());
   }

   public static void registerProvider(PlayerMarkerProvider provider) {
      PROVIDERS.addIfAbsent(Objects.requireNonNull(provider, "provider"));
   }

   public static void unregisterProvider(PlayerMarkerProvider provider) {
      PROVIDERS.remove(provider);
   }

   public static void clear() {
      synchronized (SERVER_LOCK) {
         SERVER_BY_ID.clear();
         serverSnapshot = List.of();
      }
   }
}
