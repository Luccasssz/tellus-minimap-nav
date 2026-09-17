package com.yucareux.tellusminimap.client.widget.map;

import com.yucareux.tellusminimap.world.data.source.Geocoder;
import java.io.IOException;

/**
 * TM52.2 shared forward-search facade used by both the full map and world-creation spawn map.
 *
 * <p>The implementation deliberately stays instance-scoped so cancelling a search on one screen
 * cannot abort an unrelated request on another screen. Both screens nevertheless use the exact
 * same provider chain, cache/history behavior and result contract.</p>
 */
public final class PlaceSearchService implements Geocoder {
   private final AtlasSearchGeocoder backend = new AtlasSearchGeocoder();

   @Override public double[] get(String place) { return null; }
   @Override public Suggestion[] suggest(String place) throws IOException { return this.backend.suggestRemote(place); }

   public Suggestion[] searchSubmitted(String place) throws IOException { return this.backend.searchSubmitted(place); }
   public Suggestion[] suggestLocal(String place) { return this.backend.suggestLocal(place); }
   public Suggestion[] suggestRemote(String place) throws IOException { return this.backend.suggestRemote(place); }
   public boolean hasRemoteAutocompleteProvider() { return this.backend.hasRemoteAutocompleteProvider(); }

   @Override public void cancelActiveRequests() { this.backend.cancelActiveRequests(); }

   public static void clearSearchHistory() { AtlasSearchGeocoder.clearSearchHistory(); }
   public static int searchHistoryEntries() { return AtlasSearchGeocoder.searchHistoryEntries(); }
}
