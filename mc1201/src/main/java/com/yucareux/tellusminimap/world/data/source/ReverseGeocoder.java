package com.yucareux.tellusminimap.world.data.source;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public interface ReverseGeocoder {
   CompletableFuture<ReverseGeocoder.Result> reverse(double latitude, double longitude, Locale locale);

   default void cancelActiveRequests() {
   }

   record Result(String provider, String displayName, String countryCode, Map<String, String> address) {
      public Result {
         provider = provider == null ? "" : provider;
         displayName = displayName == null ? "" : displayName;
         countryCode = countryCode == null ? "" : countryCode.toLowerCase(Locale.ROOT);
         address = address == null ? Map.of() : Map.copyOf(address);
      }

      public String field(String key) {
         return key == null ? "" : this.address.getOrDefault(key, "");
      }
   }
}
