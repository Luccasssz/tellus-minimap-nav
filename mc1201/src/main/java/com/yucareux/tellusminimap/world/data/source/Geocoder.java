package com.yucareux.tellusminimap.world.data.source;

import java.io.IOException;

public interface Geocoder {
   double[] get(String var1) throws IOException;

   Geocoder.Suggestion[] suggest(String var1) throws IOException;

   /** Cancels any currently active network requests when supported by the provider. */
   default void cancelActiveRequests() {
   }

   public record Suggestion(String displayName, String context, double latitude, double longitude) {
      public Suggestion(String displayName, double latitude, double longitude) {
         this(displayName, "", latitude, longitude);
      }
   }
}
