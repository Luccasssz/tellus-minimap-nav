package com.yucareux.tellusminimap.client.player;

import java.util.Collection;
import java.util.UUID;

/** Optional extension point for future team/group mods that want to contribute map player markers. */
public interface PlayerMarkerProvider {
   Collection<PlayerMarker> markers();

   record PlayerMarker(UUID uuid, String name, double latitude, double longitude, float yaw) {}
}
