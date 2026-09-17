package com.yucareux.tellusminimap.client.widget.map;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.runtime.ClientAsyncScheduler;
import com.yucareux.tellusminimap.world.data.source.Geocoder;
import com.yucareux.tellusminimap.world.data.source.GeocoderException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Owns place-search request state independently from Minecraft widget rendering.
 *
 * <p>The controller preserves the widget's two isolated latest-only lanes: autocomplete has a
 * debounce/local-first merge path while explicit search remains independent. Request generations
 * and lifecycle generations reject stale completions before they can change visible state.</p>
 */
final class PlaceSearchController implements AutoCloseable {
   static final int SUGGESTION_COUNT = 5;
   private static final long SUGGESTION_DEBOUNCE_MS = 260L;
   private static final boolean REMOTE_AUTOCOMPLETE = !Boolean.getBoolean("tellusminimap.search.disableAutocomplete");

   private final Geocoder searchGeocoder;
   private final Geocoder suggestionGeocoder;
   private final SearchResultHandler searchHandler;
   private final Consumer<Runnable> uiExecutor;
   private final Supplier<String> currentInput;
   private final ClientAsyncScheduler.LatestOnlyLane suggestionLane = ClientAsyncScheduler.latestOnlyLane();
   private final ClientAsyncScheduler.LatestOnlyLane searchLane = ClientAsyncScheduler.latestOnlyLane();
   private final List<Geocoder.Suggestion> suggestions = new ArrayList<>(SUGGESTION_COUNT);
   private final AtomicLong lifecycle = new AtomicLong(1L);
   private final AtomicLong suggestionRequestId = new AtomicLong();
   private final AtomicLong searchRequestId = new AtomicLong();

   private ScheduledFuture<?> pendingSuggestSchedule;
   private Future<?> pendingSuggestRequest;
   private Future<?> pendingSearchRequest;
   private volatile Status state = Status.IDLE;
   private boolean pauseSuggestions;
   private boolean closed;
   private String lastInputText = "";
   private long suggestionVersion;
   private long inputVersion;

   PlaceSearchController(Geocoder geocoder, SearchResultHandler searchHandler, Consumer<Runnable> uiExecutor, Supplier<String> currentInput) {
      this.searchGeocoder = Objects.requireNonNull(geocoder, "geocoder");
      this.suggestionGeocoder = geocoder instanceof PlaceSearchService ? new PlaceSearchService()
         : geocoder instanceof AtlasSearchGeocoder ? new AtlasSearchGeocoder() : geocoder;
      this.searchHandler = Objects.requireNonNull(searchHandler, "searchHandler");
      this.uiExecutor = Objects.requireNonNull(uiExecutor, "uiExecutor");
      this.currentInput = Objects.requireNonNull(currentInput, "currentInput");
   }

   void tickInput(String text) {
      if (this.closed) return;
      String normalized = text == null ? "" : text.trim();
      if (normalized.equals(this.lastInputText)) return;
      if (this.pendingSearchRequest != null && !this.pendingSearchRequest.isDone()) this.cancelSearchLane();
      this.lastInputText = normalized;
      this.inputVersion++;
      this.pauseSuggestions = false;
      this.state = normalized.isEmpty() ? Status.IDLE : Status.TYPING;
      if (normalized.isEmpty()) {
         this.cancelSuggestionLane();
         this.clearSuggestions();
      } else {
         // Recent player-selected results are always available. Remote autocomplete remains opt-in
         // by provider capability and never falls back to the public Nominatim endpoint.
         this.scheduleSuggestions(normalized);
      }
   }

   Status state() {
      return this.state;
   }

   boolean isClosed() {
      return this.closed;
   }

   List<Geocoder.Suggestion> suggestions() {
      return List.copyOf(this.suggestions);
   }

   long suggestionVersion() {
      return this.suggestionVersion;
   }

   long inputVersion() {
      return this.inputVersion;
   }

   void typing() {
      if (!this.closed) this.state = Status.TYPING;
   }

   void escape() {
      if (this.closed) return;
      this.lastInputText = "";
      this.inputVersion++;
      this.pauseSuggestions = true;
      this.cancelAllRequests();
      this.clearSuggestions();
      this.state = Status.IDLE;
   }

   void prepareAccept() {
      if (this.closed) return;
      this.pauseSuggestions = true;
      this.cancelSuggestionLane();
      this.clearSuggestions();
   }

   void acceptCoordinate(double latitude, double longitude, String preferredTitle) {
      if (this.closed) return;
      this.state = Status.FOUND;
      this.searchHandler.handle(latitude, longitude, preferredTitle);
   }

   void acceptSuggestion(Geocoder.Suggestion suggestion, String displayName) {
      if (this.closed) return;
      this.pauseSuggestions = true;
      this.cancelSuggestionLane();
      this.clearSuggestions();
      this.lastInputText = Objects.requireNonNullElse(displayName, "").trim();
      this.inputVersion++;
      this.state = Status.FOUND;
      this.searchHandler.handle(suggestion.latitude(), suggestion.longitude(), displayName);
   }

   void search(String text) {
      String query = text == null ? "" : text.trim();
      if (query.isEmpty() || this.closed) return;
      this.cancelSearchLane();
      long requestId = this.searchRequestId.incrementAndGet();
      long lifecycleId = this.lifecycle.get();
      this.state = Status.SEARCHING;
      try {
         this.pendingSearchRequest = this.searchLane.submit(() -> {
            try {
               if (this.searchGeocoder instanceof PlaceSearchService search) {
                  Geocoder.Suggestion[] candidates = search.searchSubmitted(query);
                  this.uiExecutor.accept(() -> this.applySubmittedSearch(lifecycleId, requestId, query, candidates, null));
                  return;
               }
               if (this.searchGeocoder instanceof AtlasSearchGeocoder atlas) {
                  Geocoder.Suggestion[] candidates = atlas.searchSubmitted(query);
                  this.uiExecutor.accept(() -> this.applySubmittedSearch(lifecycleId, requestId, query, candidates, null));
                  return;
               }

               // Compatibility path for custom Geocoder implementations. Built-in Atlas search
               // never enters this branch because free text must remain candidate-based.
               double[] result = this.searchGeocoder.get(query);
               this.uiExecutor.accept(() -> {
                  if (!this.acceptsSearchResult(lifecycleId, requestId, query)) return;
                  if (result == null) {
                     this.state = Status.NOT_FOUND;
                  } else if (!validSearchResult(result)) {
                     this.state = Status.ERROR;
                     TellusMinimap.LOGGER.warn("Place search returned an invalid coordinate result");
                  } else {
                     this.searchHandler.handle(result[0], result[1], query);
                     this.state = Status.FOUND;
                  }
               });
            } catch (Exception error) {
               if (this.searchGeocoder instanceof PlaceSearchService || this.searchGeocoder instanceof AtlasSearchGeocoder) {
                  this.uiExecutor.accept(() -> this.applySubmittedSearch(lifecycleId, requestId, query, null, error));
               } else {
                  this.uiExecutor.accept(() -> {
                     if (!this.acceptsSearchResult(lifecycleId, requestId, query)) return;
                     this.state = classify(error);
                  });
               }
               TellusMinimap.LOGGER.debug("Place search failed (query length {})", query.length(), error);
            }
         });
      } catch (RejectedExecutionException rejected) {
         if (this.acceptsSearchResult(lifecycleId, requestId, query)) this.state = Status.ERROR;
         TellusMinimap.LOGGER.debug("Place search executor rejected a request", rejected);
      }
   }

   private void applySubmittedSearch(long lifecycleId, long requestId, String text, Geocoder.Suggestion[] candidates, Throwable failure) {
      if (!this.acceptsSearchResult(lifecycleId, requestId, text)) return;
      this.pauseSuggestions = true;
      this.suggestions.clear();
      if (failure != null) {
         this.state = classify(failure);
         this.bumpSuggestionVersion();
         return;
      }

      // Coordinates are accepted only after the player explicitly chooses a candidate.
      if (candidates != null) {
         for (Geocoder.Suggestion suggestion : candidates) {
            if (suggestion == null || !validCoordinate(suggestion.latitude(), suggestion.longitude())) continue;
            if (containsSuggestion(this.suggestions, suggestion)) continue;
            this.suggestions.add(suggestion);
            if (this.suggestions.size() >= SUGGESTION_COUNT) break;
         }
      }
      this.state = this.suggestions.isEmpty() ? Status.NOT_FOUND : Status.READY;
      this.bumpSuggestionVersion();
   }

   private boolean acceptsSearchResult(long lifecycleId, long requestId, String text) {
      return !this.closed
         && lifecycleId == this.lifecycle.get()
         && requestId == this.searchRequestId.get()
         && text.equals(this.currentInput.get().trim());
   }

   private void scheduleSuggestions(String text) {
      this.cancelSuggestionLane();
      this.clearSuggestions();
      long requestId = this.suggestionRequestId.incrementAndGet();
      long lifecycleId = this.lifecycle.get();
      this.state = Status.WAITING_SUGGESTIONS;
      boolean remoteAvailable = REMOTE_AUTOCOMPLETE;
      if (this.suggestionGeocoder instanceof PlaceSearchService search) {
         Geocoder.Suggestion[] local = search.suggestLocal(text);
         if (local != null && local.length > 0) this.applySuggestions(lifecycleId, requestId, text, local, null, false);
         remoteAvailable = remoteAvailable && search.hasRemoteAutocompleteProvider();
      } else if (this.suggestionGeocoder instanceof AtlasSearchGeocoder atlas) {
         Geocoder.Suggestion[] local = atlas.suggestLocal(text);
         if (local != null && local.length > 0) this.applySuggestions(lifecycleId, requestId, text, local, null, false);
         remoteAvailable = remoteAvailable && atlas.hasRemoteAutocompleteProvider();
      }
      if (!remoteAvailable) {
         if (this.suggestions.isEmpty()) this.state = Status.TYPING;
         return;
      }
      try {
         this.pendingSuggestSchedule = ClientAsyncScheduler.schedule(() -> {
            if (this.closed || this.pauseSuggestions || lifecycleId != this.lifecycle.get()) return;
            this.state = Status.SUGGESTING;
            try {
               this.pendingSuggestRequest = this.suggestionLane.submit(() -> {
                  Geocoder.Suggestion[] result = null;
                  Throwable failure = null;
                  try {
                     result = this.suggestionGeocoder instanceof PlaceSearchService search
                        ? search.suggestRemote(text)
                        : this.suggestionGeocoder instanceof AtlasSearchGeocoder atlas
                           ? atlas.suggestRemote(text)
                           : this.suggestionGeocoder.suggest(text);
                  } catch (Throwable error) {
                     failure = error;
                  }
                  Geocoder.Suggestion[] finalResult = result;
                  Throwable finalFailure = failure;
                  this.uiExecutor.accept(() -> this.applySuggestions(lifecycleId, requestId, text, finalResult, finalFailure, true));
               });
            } catch (RejectedExecutionException rejected) {
               this.uiExecutor.accept(() -> this.applySuggestions(lifecycleId, requestId, text, null, rejected, true));
            }
         }, SUGGESTION_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
      } catch (RejectedExecutionException rejected) {
         this.state = Status.ERROR;
         TellusMinimap.LOGGER.debug("Place suggestion scheduler rejected a request", rejected);
      }
   }

   private void applySuggestions(long lifecycleId, long requestId, String text, Geocoder.Suggestion[] result, Throwable failure, boolean merge) {
      if (this.closed || lifecycleId != this.lifecycle.get() || requestId != this.suggestionRequestId.get()) return;
      if (this.pauseSuggestions || !text.equals(this.currentInput.get().trim())) return;
      if (!merge) this.suggestions.clear();
      if (failure != null) {
         if (this.suggestions.isEmpty()) {
            this.state = classify(failure);
            this.clearSuggestions();
         } else {
            this.state = Status.READY;
         }
         return;
      }
      if (result != null) {
         List<Geocoder.Suggestion> incoming = new ArrayList<>(SUGGESTION_COUNT);
         for (Geocoder.Suggestion suggestion : result) {
            if (suggestion != null && validCoordinate(suggestion.latitude(), suggestion.longitude())
               && !containsSuggestion(this.suggestions, suggestion) && !containsSuggestion(incoming, suggestion)) {
               incoming.add(suggestion);
            }
         }
         if (merge && !incoming.isEmpty()) {
            int remoteSlots = Math.min(2, incoming.size());
            while (this.suggestions.size() > SUGGESTION_COUNT - remoteSlots) {
               this.suggestions.remove(this.suggestions.size() - 1);
            }
         }
         for (Geocoder.Suggestion suggestion : incoming) {
            if (this.suggestions.size() >= SUGGESTION_COUNT) break;
            this.suggestions.add(suggestion);
         }
      }
      if (this.suggestions.isEmpty()) {
         // Autocomplete returning nothing is not the same as a submitted search returning nothing.
         // Keep the field submit-ready so zero-config users are invited to press Enter for the
         // one-shot Nominatim/Atlas/AMap search instead of seeing a false "No results" state.
         this.state = Status.TYPING;
         this.clearSuggestions();
      } else {
         this.state = Status.READY;
         this.bumpSuggestionVersion();
      }
   }

   private void clearSuggestions() {
      if (this.suggestions.isEmpty()) return;
      this.suggestions.clear();
      this.bumpSuggestionVersion();
   }

   private void bumpSuggestionVersion() {
      this.suggestionVersion++;
   }

   private void cancelSuggestionLane() {
      this.suggestionRequestId.incrementAndGet();
      if (this.pendingSuggestSchedule != null) {
         this.pendingSuggestSchedule.cancel(true);
         this.pendingSuggestSchedule = null;
      }
      if (this.pendingSuggestRequest != null) {
         this.pendingSuggestRequest.cancel(true);
         this.pendingSuggestRequest = null;
         this.suggestionLane.cancel();
      }
      // Never cancel a shared custom provider from the suggestion lane: doing so would also abort
      // an unrelated explicit search. Built-in Atlas autocomplete owns a dedicated instance.
      if (this.suggestionGeocoder != this.searchGeocoder) this.suggestionGeocoder.cancelActiveRequests();
   }

   private void cancelSearchLane() {
      this.searchRequestId.incrementAndGet();
      if (this.pendingSearchRequest != null) {
         this.pendingSearchRequest.cancel(true);
         this.pendingSearchRequest = null;
         this.searchLane.cancel();
      }
      this.searchGeocoder.cancelActiveRequests();
   }

   private void cancelAllRequests() {
      this.cancelSuggestionLane();
      this.cancelSearchLane();
   }

   @Override
   public void close() {
      if (this.closed) return;
      this.closed = true;
      this.lifecycle.incrementAndGet();
      this.cancelAllRequests();
      this.searchGeocoder.cancelActiveRequests();
      if (this.suggestionGeocoder != this.searchGeocoder) this.suggestionGeocoder.cancelActiveRequests();
      this.suggestionLane.close();
      this.searchLane.close();
      this.clearSuggestions();
   }

   private static boolean containsSuggestion(List<Geocoder.Suggestion> values, Geocoder.Suggestion candidate) {
      long lat = Math.round(candidate.latitude() * 10000.0);
      long lon = Math.round(candidate.longitude() * 10000.0);
      for (Geocoder.Suggestion value : values) {
         if (Math.round(value.latitude() * 10000.0) == lat && Math.round(value.longitude() * 10000.0) == lon) return true;
      }
      return false;
   }

   private static boolean validSearchResult(double[] result) {
      return result.length >= 2 && validCoordinate(result[0], result[1]);
   }

   private static boolean validCoordinate(double latitude, double longitude) {
      return Double.isFinite(latitude)
         && Double.isFinite(longitude)
         && latitude >= -SlippyMapPoint.MAX_MERCATOR_LATITUDE
         && latitude <= SlippyMapPoint.MAX_MERCATOR_LATITUDE
         && longitude >= -180.0
         && longitude <= 180.0;
   }

   private static Status classify(Throwable error) {
      Throwable cursor = error;
      while (cursor != null && cursor.getCause() != cursor) {
         if (cursor instanceof GeocoderException geocoder) {
            return switch (geocoder.reason()) {
               case OFFLINE -> Status.OFFLINE;
               case TIMEOUT -> Status.TIMEOUT;
               case RATE_LIMITED -> Status.RATE_LIMITED;
               case SERVER_ERROR, HTTP_ERROR -> Status.SERVER_ERROR;
               case CANCELLED -> Status.CANCELLED;
               default -> Status.ERROR;
            };
         }
         cursor = cursor.getCause();
      }
      return error instanceof IOException ? Status.OFFLINE : Status.ERROR;
   }

   enum Status {
      IDLE,
      TYPING,
      WAITING_SUGGESTIONS,
      SUGGESTING,
      READY,
      SEARCHING,
      FOUND,
      NOT_FOUND,
      OFFLINE,
      TIMEOUT,
      RATE_LIMITED,
      SERVER_ERROR,
      CANCELLED,
      ERROR
   }

   @FunctionalInterface
   interface SearchResultHandler {
      void handle(double latitude, double longitude, String preferredTitle);
   }
}
