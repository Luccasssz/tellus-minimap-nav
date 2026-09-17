package com.yucareux.tellusminimap.world.data.source;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Short-budget online reverse resolver for encyclopedia/context work.
 *
 * <p>Photon and Nominatim are independent online sources. Fine TOWN/VILLAGE requests wait for
 * the requested field instead of treating an unrelated admin3 result as complete. Normal request
 * completion never cancels the provider-wide request group, so an older lookup cannot cancel a
 * newer lookup that happens to use the same resolver instance.</p>
 */
public final class IndependentReverseGeocoder implements ReverseGeocoder {
   public enum Target { COUNTRY, ADMIN1, ADMIN2, ADMIN3, TOWN, VILLAGE }

   private final PhotonReverseGeocoder photon = new PhotonReverseGeocoder();
   private final NominatimReverseGeocoder nominatim = new NominatimReverseGeocoder();

   @Override
   public CompletableFuture<Result> reverse(double latitude, double longitude, Locale locale) {
      return this.reverse(latitude, longitude, locale, Target.ADMIN3);
   }

   public CompletableFuture<Result> reverse(double latitude, double longitude, Locale locale, Target target) {
      Target required = target == null ? Target.ADMIN3 : target;
      return firstWave(latitude, longitude, locale, required);
   }

   private CompletableFuture<Result> firstWave(double latitude, double longitude, Locale locale, Target target) {
      CompletableFuture<Result> winner = new CompletableFuture<>();
      AtomicReference<Result> best = new AtomicReference<>();
      AtomicBoolean nominatimDone = new AtomicBoolean(false);

      CompletableFuture<Result> photonFuture = safe(this.photon.reverse(latitude, longitude, locale));
      photonFuture.whenComplete((value, error) -> {
         accept(winner, best, value, target, !isPhotonLanguageFallback(value));
         if (nominatimDone.get() && !winner.isDone()) winner.complete(best.get());
      });

      long nominatimDelayMs = target == Target.TOWN || target == Target.VILLAGE ? 0L : 900L;
      CompletableFuture.runAsync(() -> {
         if (winner.isDone()) return;
         CompletableFuture<Result> nominatimFuture = safe(
            this.nominatim.reverseAtZoom(latitude, longitude, locale, nominatimZoom(target))
         );
         nominatimFuture.whenComplete((value, error) -> {
            accept(winner, best, value, target, true);
            nominatimDone.set(true);
            if (photonFuture.isDone() && !winner.isDone()) winner.complete(best.get());
         });
      }, CompletableFuture.delayedExecutor(nominatimDelayMs, TimeUnit.MILLISECONDS));

      long ceilingMs = target == Target.TOWN || target == Target.VILLAGE ? 5600L : 4800L;
      CompletableFuture.runAsync(() -> {
         if (!winner.isDone()) winner.complete(best.get());
      }, CompletableFuture.delayedExecutor(ceilingMs, TimeUnit.MILLISECONDS));
      return winner;
   }

   private static CompletableFuture<Result> safe(CompletableFuture<Result> future) {
      if (future == null) return CompletableFuture.completedFuture(null);
      return future.exceptionally(error -> null);
   }

   private static void accept(
      CompletableFuture<Result> winner, AtomicReference<Result> best, Result candidate, Target target, boolean mayComplete
   ) {
      if (candidate == null) return;
      best.updateAndGet(current -> CompositeReverseGeocoder.mergeBest(current, candidate));
      Result merged = best.get();
      if (mayComplete && satisfies(merged, target) && !winner.isDone()) winner.complete(merged);
   }

   private static boolean isPhotonLanguageFallback(Result result) {
      return result != null && result.provider() != null
         && result.provider().toLowerCase(Locale.ROOT).startsWith("photon-fallback");
   }

   static boolean satisfies(Result result, Target target) {
      if (result == null) return false;
      Map<String, String> a = result.address();
      if (a == null) return false;
      return switch (target == null ? Target.ADMIN3 : target) {
         case COUNTRY -> hasAny(a, "country") || !clean(result.countryCode()).isBlank();
         case ADMIN1 -> hasAny(a, "admin1", "state", "province", "region");
         case ADMIN2 -> hasAny(a, "admin2", "county", "state_district", "prefecture", "municipality", "city");
         case ADMIN3 -> hasAny(a, "admin3", "district", "city_district", "borough");
         case TOWN -> hasAny(a, "town", "township", "municipality");
         case VILLAGE -> hasAny(a, "village", "hamlet");
      };
   }

   /** Nominatim address zoom aligned to the encyclopedia scope instead of always using street zoom. */
   static int nominatimZoom(Target target) {
      return switch (target == null ? Target.ADMIN3 : target) {
         case COUNTRY -> 3;
         case ADMIN1 -> 5;
         case ADMIN2 -> 10;
         case ADMIN3 -> 12;
         case TOWN -> 13;
         case VILLAGE -> 13;
      };
   }

   private static boolean hasAny(Map<String, String> values, String... keys) {
      for (String key : keys) {
         String value = values.get(key);
         if (value != null && !value.isBlank()) return true;
      }
      return false;
   }

   private static String clean(String value) { return value == null ? "" : value.trim(); }

   @Override
   public void cancelActiveRequests() {
      this.photon.cancelActiveRequests();
      this.nominatim.cancelActiveRequests();
   }
}
