package com.yucareux.tellusminimap.client.map;

import com.yucareux.tellusminimap.client.minimap.ClientMinimapState;

/**
 * Shared map zoom facade.
 *
 * <p>TM51 intentionally keeps a single zoom value for the full map, HUD minimap and settings
 * preview.  Older builds cached an independent full-map zoom here, so scrolling the large map did
 * not update the minimap until the next session.  The persisted minimap state is now the single
 * source of truth.</p>
 */
public final class ClientMapViewState {
   private ClientMapViewState() {}

   public static int zoom() {
      return ClientMinimapState.zoom();
   }

   public static void setZoom(int value) {
      ClientMinimapState.setZoom(value);
   }
}
