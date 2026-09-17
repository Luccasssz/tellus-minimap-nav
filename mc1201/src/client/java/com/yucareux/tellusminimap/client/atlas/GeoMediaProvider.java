package com.yucareux.tellusminimap.client.atlas;

import java.util.concurrent.CompletableFuture;

public interface GeoMediaProvider {
   CompletableFuture<GeoMediaSet> find(double latitude, double longitude, String language, GeoArticle article, boolean includeVideo);

   default void cancelActiveRequests() {}
}
