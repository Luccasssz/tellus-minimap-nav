package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.geo.CanonicalPlace;
import com.yucareux.tellusminimap.client.geo.PlaceAliasResolver;
import com.yucareux.tellusminimap.client.geo.PlaceIdentityStore;
import com.yucareux.tellusminimap.client.geo.PlaceResolver;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;

/**
 * Photo-only place service. TM52.2 keeps this lane completely independent from encyclopedia lookup.
 *
 * <p>The service may reuse the existing media providers, but it never calls {@link GeoKnowledgeService}
 * and never requires a {@link GeoArticle} returned by an encyclopedia provider. A tiny synthetic
 * article object is used only as the legacy media-provider query envelope.</p>
 */
public final class PlacePhotoService {
   private static final PlacePhotoService INSTANCE = new PlacePhotoService();
   private static final int MAX_ALIAS_ATTEMPTS = 4;

   private PlacePhotoService() {}
   public static PlacePhotoService get() { return INSTANCE; }

   public CompletableFuture<GeoMediaSet> lookup(
      double latitude, double longitude, AddressLabel label, String preferredName
   ) {
      String locale = languageCode();
      PlaceIdentityStore.CanonicalMatch shared = PlaceIdentityStore.get().canonicalNearest(latitude, longitude, locale, 5.0);
      CanonicalPlace place = shared == null ? null : shared.place();
      if (place == null) {
         AddressLabel safe = label == null ? AddressLabel.empty() : label;
         place = PlaceResolver.resolve(latitude, longitude, locale, safe);
      }
      if ((place == null || !place.hasIdentity()) && preferredName != null && !preferredName.isBlank()) {
         AddressLabel fallback = new AddressLabel("", "", "", preferredName, preferredName, "selected-place", false);
         place = PlaceResolver.resolve(latitude, longitude, locale, fallback);
      }
      return this.lookup(place);
   }

   public CompletableFuture<GeoMediaSet> lookup(CanonicalPlace place) {
      if (place == null || !place.hasIdentity()) return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      List<String> aliases = PlaceAliasResolver.queries(place, PlaceAliasResolver.Target.OPEN_MEDIA, place.localeTag());
      if (aliases.isEmpty()) aliases = List.of(place.displayName());
      return lookupAlias(place, aliases, 0, GeoMediaSet.EMPTY);
   }

   private CompletableFuture<GeoMediaSet> lookupAlias(
      CanonicalPlace place, List<String> aliases, int index, GeoMediaSet accumulated
   ) {
      if (index >= aliases.size() || index >= MAX_ALIAS_ATTEMPTS || !accumulated.photos().isEmpty()) {
         return CompletableFuture.completedFuture(accumulated);
      }
      String title = aliases.get(index);
      GeoArticle query = queryArticle(place, title);
      return GeoMediaService.get().lookup(place.latitude(), place.longitude(), query, false)
         .exceptionally(error -> GeoMediaSet.EMPTY)
         .thenCompose(found -> {
            GeoMediaSet merged = GeoMediaService.merge(accumulated, found);
            if (!merged.photos().isEmpty()) return CompletableFuture.completedFuture(merged);
            return lookupAlias(place, aliases, index + 1, merged);
         });
   }

   private static GeoArticle queryArticle(CanonicalPlace place, String title) {
      return new GeoArticle(
         "place-photo:" + place.identityKey() + ":" + normalize(title), title, "", "",
         place.latitude(), place.longitude(), 0.0, "", "", "", "", "", "", List.of()
      );
   }

   public void invalidate(double latitude, double longitude) { GeoMediaService.get().invalidate(latitude, longitude); }

   private static String languageCode() {
      try {
         Minecraft minecraft = Minecraft.getInstance();
         String selected = minecraft != null && minecraft.getLanguageManager() != null
            ? minecraft.getLanguageManager().getSelected() : "en_us";
         return selected == null || selected.isBlank() ? "en_us" : selected;
      } catch (RuntimeException ignored) { return Locale.getDefault().toLanguageTag(); }
   }

   private static String normalize(String value) {
      return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s/·,，.。()（）\\-—–_]", "");
   }
}
