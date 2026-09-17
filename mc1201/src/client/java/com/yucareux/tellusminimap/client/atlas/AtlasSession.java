package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.geo.PlaceIdentityStore;

/**
 * Owns Atlas client session lifecycle across knowledge, context, expansion, media and image caches.
 *
 * <p>Individual services clear only their own state. Callers that mean "end the Atlas session"
 * use this coordinator so cross-service side effects are explicit instead of being hidden behind
 * {@link GeoKnowledgeService#clearSession()}.</p>
 */
public final class AtlasSession {
   private static final AtlasSession INSTANCE = new AtlasSession();

   private AtlasSession() {}

   public static AtlasSession get() { return INSTANCE; }

   /** Clears all Atlas state using the same ordering as the legacy knowledge-service cascade. */
   public void clearSession() {
      GeoKnowledgeService.get().clearLocalSession();
      GeoContextService.get().clearSession();
      GeoKnowledgeExpansionService.get().clearSession();
      GeoMediaService.get().clearSession();
      PlaceIdentityStore.get().clear();
      RemoteImageTexture.clearSharedCache();
   }
}
