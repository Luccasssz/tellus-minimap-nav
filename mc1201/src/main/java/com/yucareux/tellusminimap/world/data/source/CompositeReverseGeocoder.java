package com.yucareux.tellusminimap.world.data.source;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Resilient zero-key <em>online-only</em> reverse-geocoding chain used by the place-name lane.
 *
 * <p>Photon starts immediately and Nominatim is a delayed repair lane. No packaged/offline place
 * database is consulted: when the network is unavailable, the place label simply stays quiet while
 * coordinates and map interaction continue to work. This keeps the default experience simple and
 * avoids shipping stale geographic names.</p>
 */
public final class CompositeReverseGeocoder implements ReverseGeocoder {
   private static final long NOMINATIM_REPAIR_DELAY_MS = 900L;
   private static final long WAVE_CEILING_MS = 7000L;
   private static final long PHOTON_BACKOFF_BASE_NANOS = TimeUnit.SECONDS.toNanos(6L);
   private static final long NOMINATIM_BACKOFF_BASE_NANOS = TimeUnit.SECONDS.toNanos(30L);
   private static final long PROVIDER_BACKOFF_MAX_NANOS = TimeUnit.MINUTES.toNanos(2L);

   private final PhotonReverseGeocoder photon = new PhotonReverseGeocoder();
   private final NominatimReverseGeocoder nominatim = new NominatimReverseGeocoder();
   private final ProviderRetryBackoff photonBackoff = new ProviderRetryBackoff(PHOTON_BACKOFF_BASE_NANOS, PROVIDER_BACKOFF_MAX_NANOS);
   private final ProviderRetryBackoff nominatimBackoff = new ProviderRetryBackoff(NOMINATIM_BACKOFF_BASE_NANOS, PROVIDER_BACKOFF_MAX_NANOS);

   @Override
   public CompletableFuture<Result> reverse(double latitude, double longitude, Locale locale) {
      return this.reverse(latitude, longitude, locale, result -> {});
   }

   /** Publish useful online results progressively while the repair lane continues in the background. */
   public CompletableFuture<Result> reverse(
      double latitude, double longitude, Locale locale, Consumer<Result> onFastResult
   ) {
      return resilientWave(latitude, longitude, locale, onFastResult == null ? result -> {} : onFastResult);
   }

   private CompletableFuture<Result> resilientWave(
      double latitude, double longitude, Locale locale, Consumer<Result> onFastResult
   ) {
      CompletableFuture<Result> winner = new CompletableFuture<>();
      AtomicReference<Result> bestOnline = new AtomicReference<>();
      AtomicBoolean photonDone = new AtomicBoolean(false);
      AtomicBoolean nominatimDone = new AtomicBoolean(false);

      long photonStart = System.nanoTime();
      if (this.photonBackoff.shouldAttempt(photonStart)) {
         this.photon.clearFailure();
         CompletableFuture<Result> photonFuture = safe(this.photon.reverse(latitude, longitude, locale));
         photonFuture.whenComplete((value, error) -> {
            updateBackoff(this.photonBackoff, value, error, this.photon.lastFailure());
            if (isUseful(value)) {
               publishFast(onFastResult, value);
               acceptOnlineCandidate(winner, bestOnline, value);
            }
            photonDone.set(true);
            completeWhenLanesFinish(winner, bestOnline.get(), true, nominatimDone.get());
         });
      } else {
         photonDone.set(true);
      }

      CompletableFuture.runAsync(() -> {
         // A complete localized Photon hierarchy is already enough for the HUD. The delayed
         // Nominatim lane is only a bounded repair path for shallow/fallback-language responses.
         if (winner.isDone() || isCompleteOnline(bestOnline.get())) {
            nominatimDone.set(true);
            completeWhenLanesFinish(winner, bestOnline.get(), photonDone.get(), true);
            return;
         }

         long nominatimStart = System.nanoTime();
         if (!this.nominatimBackoff.shouldAttempt(nominatimStart)) {
            nominatimDone.set(true);
            completeWhenLanesFinish(winner, bestOnline.get(), photonDone.get(), true);
            return;
         }
         this.nominatim.clearFailure();
         CompletableFuture<Result> nominatimFuture = safe(this.nominatim.reverse(latitude, longitude, locale));
         nominatimFuture.whenComplete((value, error) -> {
            updateBackoff(this.nominatimBackoff, value, error, this.nominatim.lastFailure());
            if (isUseful(value)) {
               publishFast(onFastResult, value);
               acceptOnlineCandidate(winner, bestOnline, value);
            }
            nominatimDone.set(true);
            completeWhenLanesFinish(winner, bestOnline.get(), photonDone.get(), true);
         });
      }, CompletableFuture.delayedExecutor(NOMINATIM_REPAIR_DELAY_MS, TimeUnit.MILLISECONDS));

      // The caller must never wait forever. null is an intentional online-unavailable result and
      // is normalized to an empty place label by the client-side manager.
      CompletableFuture.runAsync(() -> {
         if (!winner.isDone()) winner.complete(bestOnline.get());
      }, CompletableFuture.delayedExecutor(WAVE_CEILING_MS, TimeUnit.MILLISECONDS));
      return winner;
   }

   private static void publishFast(Consumer<Result> callback, Result candidate) {
      if (!isUseful(candidate)) return;
      try {
         callback.accept(candidate);
      } catch (RuntimeException ignored) {
         // Progressive delivery is advisory; a UI callback must never break the lookup.
      }
   }

   private static void acceptOnlineCandidate(
      CompletableFuture<Result> winner, AtomicReference<Result> bestOnline, Result candidate
   ) {
      if (!isUseful(candidate)) return;
      bestOnline.updateAndGet(current -> mergeBest(current, candidate));
      Result merged = bestOnline.get();
      if (isCompleteOnline(merged) && !winner.isDone()) winner.complete(merged);
   }

   private static boolean isCompleteOnline(Result result) {
      if (administrativeDepth(result) < 3) return false;
      String provider = result == null || result.provider() == null
         ? "" : result.provider().trim().toLowerCase(Locale.ROOT);
      // Photon may retry without the requested language. Keep Nominatim's short repair lane alive
      // so localized equal-depth fields still get a chance to replace fallback-language text.
      return !provider.startsWith("photon-fallback");
   }

   private static void completeWhenLanesFinish(
      CompletableFuture<Result> winner, Result bestOnline, boolean photonDone, boolean nominatimDone
   ) {
      if (photonDone && nominatimDone && !winner.isDone()) winner.complete(bestOnline);
   }

   /** Compatibility helper: choose the useful online result, otherwise return null. */
   static Result fallbackOrBest(Result bestOnline, Result ignoredFallback) {
      return isUseful(bestOnline) ? bestOnline : null;
   }

   /** Human-readable provider failures for the single outer diagnostics span. */
   public String diagnosticDetail() {
      StringBuilder detail = new StringBuilder();
      appendFailure(detail, "photon", this.photon.lastFailure());
      appendFailure(detail, "nominatim", this.nominatim.lastFailure());
      long now = System.nanoTime();
      if (!this.photonBackoff.shouldAttempt(now)) appendFailure(detail, "photon", "cooldown");
      if (!this.nominatimBackoff.shouldAttempt(now)) appendFailure(detail, "nominatim", "cooldown");
      return detail.toString();
   }

   private static void updateBackoff(ProviderRetryBackoff backoff, Result value, Throwable error, String failureDetail) {
      if (backoff == null || isCancellation(error)) return;
      if (error == null && isUseful(value)) {
         backoff.recordSuccess();
         return;
      }
      // A legitimate empty/no-match response is not a provider outage. Only transport/server/parse
      // failures enter exponential backoff.
      if (shouldBackoff(failureDetail, error)) backoff.recordFailure(System.nanoTime());
      else backoff.recordSuccess();
   }

   private static boolean shouldBackoff(String detail, Throwable error) {
      if (error != null) return true;
      String value = detail == null ? "" : detail.trim().toLowerCase(Locale.ROOT);
      if (value.isBlank() || value.equals("no useful result")) return false;
      return value.contains("http ") || value.contains("timeout") || value.contains("exception")
         || value.contains("executor busy") || value.contains("invalid response")
         || value.contains("connection") || value.contains("refused") || value.contains("reset")
         || value.contains("unreachable") || value.contains("unknownhost") || value.contains("rate limited");
   }

   @Override
   public void cancelActiveRequests() {
      this.photon.cancelActiveRequests();
      this.nominatim.cancelActiveRequests();
   }

   private static CompletableFuture<Result> safe(CompletableFuture<Result> future) {
      if (future == null) return CompletableFuture.completedFuture(null);
      return future.handle((result, error) -> {
         if (error != null && isCancellation(error)) throw new CompletionException(error);
         return error == null ? result : null;
      });
   }

   /** 0 none, 1 country/state, 2 county/prefecture/city, 3 county/district/municipal display tier. */
   public static int administrativeDepth(Result result) {
      if (result == null || result.address() == null) return isUseful(result) ? 1 : 0;
      Map<String, String> a = result.address();
      if (hasAny(a, "admin3", "district", "city_district", "borough", "localadmin")) return 3;
      if (hasAny(a, "admin2", "county", "state_district", "prefecture", "municipality", "city", "town")) return 2;
      if (hasAny(a, "admin1", "state", "province", "region", "country")) return 1;
      return isUseful(result) ? 1 : 0;
   }

   /** Backward-compatible chooser used by the custom/AMap front lane. */
   public static Result deeper(Result preferred, Result alternative) {
      return mergeBest(preferred, alternative);
   }

   /**
    * Choose the deeper provider as the identity owner, then fill fields it omitted from the other
    * provider. Equal-depth Nominatim repairs are allowed to replace Photon fallback-language data.
    */
   public static Result mergeBest(Result preferred, Result alternative) {
      if (!isUseful(preferred)) return alternative;
      if (!isUseful(alternative)) return preferred;
      int preferredDepth = administrativeDepth(preferred);
      int alternativeDepth = administrativeDepth(alternative);
      boolean repairTie = alternativeDepth == preferredDepth && isDelayedRepairOf(preferred, alternative);
      Result primary = alternativeDepth > preferredDepth || repairTie ? alternative : preferred;
      Result secondary = primary == preferred ? alternative : preferred;
      if (!compatibleCountry(primary, secondary)) return primary;
      return mergeMissing(primary, secondary);
   }

   private static boolean isDelayedRepairOf(Result preferred, Result alternative) {
      String first = preferred == null || preferred.provider() == null ? "" : preferred.provider().trim().toLowerCase(Locale.ROOT);
      String second = alternative == null || alternative.provider() == null ? "" : alternative.provider().trim().toLowerCase(Locale.ROOT);
      return first.startsWith("photon") && second.startsWith("nominatim");
   }

   /** Preserve all primary values and only fill missing fields from secondary. */
   public static Result mergeMissing(Result primary, Result secondary) {
      if (!isUseful(primary)) return secondary;
      if (!isUseful(secondary)) return primary;
      if (!compatibleCountry(primary, secondary)) return primary;
      Map<String, String> merged = new LinkedHashMap<>(secondary.address());
      merged.putAll(primary.address());
      String code = nonBlank(primary.countryCode(), secondary.countryCode());
      String display = deepestDisplay(merged, nonBlank(primary.displayName(), secondary.displayName()));
      String provider = primary.provider();
      if (!secondary.provider().isBlank() && !secondary.provider().equalsIgnoreCase(primary.provider())) {
         provider = provider.isBlank() ? secondary.provider() : provider + "+" + secondary.provider();
      }
      return new Result(provider, display, code, merged);
   }

   static boolean compatibleCountry(Result left, Result right) {
      if (left == null || right == null) return true;
      String leftCode = cleanCountry(left.countryCode());
      String rightCode = cleanCountry(right.countryCode());
      if (!leftCode.isBlank() && !rightCode.isBlank()) return leftCode.equals(rightCode);
      String leftCountry = countryName(left);
      String rightCountry = countryName(right);
      return leftCountry.isBlank() || rightCountry.isBlank() || leftCountry.equals(rightCountry);
   }

   private static String countryName(Result result) {
      if (result == null || result.address() == null) return "";
      return cleanCountry(result.address().get("country"));
   }

   private static String cleanCountry(String value) {
      return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s._-]+", "");
   }

   private static String deepestDisplay(Map<String, String> a, String fallback) {
      for (String key : new String[]{"admin3", "district", "city_district", "borough", "city", "admin2", "county", "admin1", "state", "province", "country"}) {
         String value = a.get(key);
         if (value != null && !value.isBlank()) return value.trim();
      }
      return fallback == null ? "" : fallback.trim();
   }

   private static String nonBlank(String a, String b) {
      return a != null && !a.isBlank() ? a.trim() : b == null ? "" : b.trim();
   }

   private static void appendFailure(StringBuilder out, String provider, String failure) {
      if (failure == null || failure.isBlank()) return;
      if (out.length() > 0) out.append("; ");
      out.append(provider).append('=').append(failure);
   }

   private static boolean hasAny(Map<String, String> values, String... keys) {
      if (values == null || values.isEmpty()) return false;
      for (String key : keys) {
         String value = values.get(key);
         if (value != null && !value.isBlank()) return true;
      }
      return false;
   }

   private static boolean isUseful(Result result) {
      if (result == null) return false;
      if (result.displayName() != null && !result.displayName().isBlank()) return true;
      if (result.address() == null || result.address().isEmpty()) return false;
      for (String value : result.address().values()) if (value != null && !value.isBlank()) return true;
      return false;
   }

   private static boolean isCancellation(Throwable error) {
      Throwable current = error;
      while (current != null) {
         if (current instanceof CancellationException) return true;
         current = current.getCause();
      }
      return false;
   }
}
