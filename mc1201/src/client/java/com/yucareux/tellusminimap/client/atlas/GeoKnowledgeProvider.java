package com.yucareux.tellusminimap.client.atlas;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public interface GeoKnowledgeProvider {
   CompletableFuture<Optional<GeoArticle>> findNearest(double latitude, double longitude, String language);

   /** Cancel network work owned by this provider when the client leaves the Atlas session. */
   default void cancelActiveRequests() {}
}
