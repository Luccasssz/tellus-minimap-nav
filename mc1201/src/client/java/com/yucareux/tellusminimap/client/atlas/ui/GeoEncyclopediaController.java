package com.yucareux.tellusminimap.client.atlas.ui;

import com.yucareux.tellusminimap.client.atlas.GeoArticle;
import com.yucareux.tellusminimap.client.atlas.GeoAdminLevel;
import com.yucareux.tellusminimap.client.atlas.ClientAtlasState;
import com.yucareux.tellusminimap.client.atlas.GeoContext;
import com.yucareux.tellusminimap.client.atlas.GeoContextService;
import com.yucareux.tellusminimap.client.atlas.GeoKnowledgeExpansion;
import com.yucareux.tellusminimap.client.atlas.GeoKnowledgeExpansionService;
import com.yucareux.tellusminimap.client.atlas.GeoKnowledgeService;
import com.yucareux.tellusminimap.client.atlas.GeoMediaService;
import com.yucareux.tellusminimap.client.atlas.GeoMediaSet;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Owns the asynchronous encyclopedia request state independently from Minecraft screen rendering.
 *
 * <p>The controller intentionally preserves the screen's existing orchestration semantics: context
 * starts with the primary article request, article completion starts media plus long-form expansion,
 * and completed expansion is allowed to request video metadata even when the page is too short to
 * reach the scroll threshold. Rendering, scrolling, carousel state and hitboxes remain screen-owned.</p>
 */
final class GeoEncyclopediaController implements AutoCloseable {
   private final double latitude;
   private final double longitude;
   private final String preferredTitle;
   private final Backend backend;
   private GeoAdminLevel adminLevel;

   private CompletableFuture<Optional<GeoArticle>> request;
   private CompletableFuture<Optional<GeoArticle>> upgradeRequest;
   private CompletableFuture<GeoMediaSet> mediaRequest;
   private CompletableFuture<GeoMediaSet> videoRequest;
   private CompletableFuture<GeoContext> contextRequest;
   private CompletableFuture<GeoKnowledgeExpansion> expansionRequest;
   private GeoArticle article;
   private GeoMediaSet media = GeoMediaSet.EMPTY;
   private GeoContext context = GeoContext.EMPTY;
   private GeoKnowledgeExpansion expansion = GeoKnowledgeExpansion.EMPTY;
   private boolean finished;
   private boolean upgradeFinished;
   private boolean richUpgradeApplied;
   private boolean mediaFinished;
   private boolean videoFinished;
   private boolean videoRequested;
   private boolean contextFinished;
   private boolean expansionFinished;
   private boolean expansionRequested;
   private boolean preferredTitleActive = true;
   private boolean refreshing;
   private boolean refreshChanged;
   private boolean refreshFailed;
   private RefreshResult refreshResult = RefreshResult.NONE;
   private long lastRefreshFinishedNanos;
   private long mediaVersion;
   private boolean closed;
   private boolean fullContent;

   void enableFullContent() {
      this.fullContent = true;
      if (this.finished) this.requestExpansionIfNeeded();
   }

   private void resetSecondaryContent() {
      // Service futures may be shared cache entries. Detach this view without cancelling them.
      this.mediaRequest = null;
      this.videoRequest = null;
      this.expansionRequest = null;
      this.media = GeoMediaSet.EMPTY;
      this.expansion = GeoKnowledgeExpansion.EMPTY;
      this.mediaFinished = false;
      this.videoFinished = false;
      this.expansionFinished = false;
      this.videoRequested = false;
      this.expansionRequested = false;
      this.mediaVersion++;
   }

   private void replaceArticle(GeoArticle next) {
      if (Objects.equals(this.article, next)) return;
      if (this.refreshing) {
         this.mediaRequest = null;
         this.videoRequest = null;
         this.expansionRequest = null;
         this.mediaFinished = false;
         this.videoFinished = false;
         this.expansionFinished = false;
         this.videoRequested = false;
         this.expansionRequested = false;
      } else {
         this.resetSecondaryContent();
      }
      this.article = next;
   }

   @Override
   public void close() {
      this.closed = true;
      this.request = null;
      this.upgradeRequest = null;
      this.contextRequest = null;
      this.resetSecondaryContent();
   }

   GeoEncyclopediaController(double latitude, double longitude, String preferredTitle, GeoArticle initialArticle) {
      this(latitude, longitude, preferredTitle, initialArticle, ProductionBackend.INSTANCE);
   }

   GeoEncyclopediaController(double latitude, double longitude, String preferredTitle, GeoArticle initialArticle, Backend backend) {
      this.latitude = latitude;
      this.longitude = longitude;
      this.preferredTitle = Objects.requireNonNullElse(preferredTitle, "").trim();
      this.backend = Objects.requireNonNull(backend, "backend");
      this.adminLevel = ClientAtlasState.adminLevel();
      // A compact-card article is a latency baseline, not final identity authority. Show it
      // immediately, but still run the normal coordinate/admin revalidation in the background.
      // An empty/failed refinement must not erase useful content the player already saw.
      if (initialArticle != null && !initialArticle.title().isBlank()) this.article = initialArticle;
   }

   void init() {
      if (this.closed) return;
      if (this.request == null && !this.finished) {
         this.request = this.backend.lookupArticle(this.latitude, this.longitude,
            this.preferredTitleActive ? this.preferredTitle : "", this.adminLevel);
         this.upgradeFinished = false;
         this.upgradeRequest = this.backend.lookupUpgrade(this.latitude, this.longitude,
            this.preferredTitleActive ? this.preferredTitle : "", this.adminLevel);
      }
      if (this.contextRequest == null && !this.contextFinished) {
         this.contextRequest = this.backend.resolveContext(this.latitude, this.longitude, this.adminLevel);
      }
   }

   void tick(int scroll) {
      if (this.closed) return;
      if (!this.finished && this.request != null && this.request.isDone()) {
         this.finished = true;
         GeoArticle refined = null;
         try { refined = this.request.join().orElse(null); }
         catch (RuntimeException ignored) { if (this.refreshing) this.refreshFailed = true; }
         if (!this.richUpgradeApplied && shouldReplaceArticle(this.article, refined) && !Objects.equals(this.article, refined)) {
            this.replaceArticle(refined);
            if (this.refreshing) this.refreshChanged = true;
         } else if (this.refreshing && refined == null) {
            this.refreshFailed = true;
         }
         if (this.article != null) this.ensureSecondaryRequests();
      }
      this.collectUpgradeResult();
      this.collectSecondaryResults();
      this.finishRefreshIfReady();
      if (this.article != null && scroll > 180) this.requestVideosIfNeeded();
   }

   void requestExpansionIfNeeded() {
      if (this.closed || !this.fullContent || this.article == null || this.article.isPlaceInfo() || this.expansionRequested) return;
      this.expansionRequested = true;
      this.expansionRequest = this.backend.lookupExpansion(this.article, this.latitude, this.longitude);
   }

   void requestVideosIfNeeded() {
      if (this.closed || !this.fullContent || this.article == null || this.article.isPlaceInfo() || this.videoRequested) return;
      this.videoRequested = true;
      this.videoRequest = this.backend.lookupVideos(this.latitude, this.longitude, this.article);
   }

   void retry() {
      this.retry(ClientAtlasState.adminLevel());
   }

   void retry(GeoAdminLevel level) {
      if (!this.canRefresh()) return;
      GeoAdminLevel nextLevel = level == null ? GeoAdminLevel.ADMIN3 : level;
      if (nextLevel != this.adminLevel) this.preferredTitleActive = false;
      this.adminLevel = nextLevel;
      this.refreshing = true;
      this.refreshChanged = false;
      this.refreshFailed = false;
      this.refreshResult = RefreshResult.NONE;
      this.backend.invalidate(this.latitude, this.longitude);
      this.contextRequest = this.backend.resolveContext(this.latitude, this.longitude, this.adminLevel);
      this.contextFinished = false;
      // Refresh is non-destructive: the current article/media/context stay on-screen until newer
      // successful data is ready. Provider errors therefore leave a useful last-known-good page.
      this.request = this.backend.lookupArticle(this.latitude, this.longitude,
         this.preferredTitleActive ? this.preferredTitle : "", this.adminLevel);
      this.upgradeFinished = false;
      this.richUpgradeApplied = false;
      this.upgradeRequest = this.backend.lookupUpgrade(this.latitude, this.longitude,
         this.preferredTitleActive ? this.preferredTitle : "", this.adminLevel);
      this.finished = false;
      this.mediaRequest = null;
      this.videoRequest = null;
      this.expansionRequest = null;
      this.mediaFinished = false;
      this.videoFinished = false;
      this.expansionFinished = false;
      this.videoRequested = false;
      this.expansionRequested = false;
   }

   boolean refreshing() { return this.refreshing; }
   String refreshFeedbackKey() {
      if (this.refreshing || this.refreshResult == RefreshResult.NONE
         || System.nanoTime() - this.lastRefreshFinishedNanos > 3_500_000_000L) return "";
      return switch (this.refreshResult) {
         case UPDATED -> "gui.tellus_minimap.encyclopedia.refresh_updated";
         case UNCHANGED -> "gui.tellus_minimap.encyclopedia.refresh_unchanged";
         case FAILED -> "gui.tellus_minimap.encyclopedia.refresh_failed";
         default -> "";
      };
   }
   boolean canRefresh() {
      if (this.closed || this.refreshing || !this.articleLookupSettled() || !this.contextFinished) return false;
      return this.lastRefreshFinishedNanos == 0L || System.nanoTime() - this.lastRefreshFinishedNanos >= 2_000_000_000L;
   }

   GeoArticle article() { return this.article; }
   GeoMediaSet media() { return this.media; }
   GeoContext context() { return this.context; }
   GeoKnowledgeExpansion expansion() { return this.expansion; }
   GeoAdminLevel adminLevel() { return this.adminLevel; }

   /** Display entity for the currently selected COUNTRY/ADMIN1/ADMIN2/ADMIN3 scope. */
   String selectedContextTitle() {
      if (!this.contextFinished || this.context == null || this.context == GeoContext.EMPTY) return "";
      if (this.context.water()) return this.context.preciseLocality();
      GeoAdminLevel effective = this.context.nearestAvailable(this.adminLevel);
      return this.context.titleFor(effective);
   }
   boolean finished() { return this.finished; }
   boolean articleLookupSettled() { return this.finished && this.upgradeFinished; }
   boolean mediaFinished() { return this.mediaFinished; }
   boolean videoFinished() { return this.videoFinished; }
   boolean videoRequested() { return this.videoRequested; }
   boolean contextFinished() { return this.contextFinished; }
   boolean expansionFinished() { return this.expansionFinished; }
   boolean expansionRequested() { return this.expansionRequested; }
   long mediaVersion() { return this.mediaVersion; }

   private void collectUpgradeResult() {
      if (this.upgradeRequest == null || !this.upgradeRequest.isDone()) return;
      GeoArticle upgraded = null;
      try { upgraded = this.upgradeRequest.join().orElse(null); }
      catch (RuntimeException ignored) {}
      this.upgradeRequest = null;
      this.upgradeFinished = true;
      if (upgraded == null || upgraded.isPlaceInfo()) return;

      if (!shouldReplaceArticle(this.article, upgraded)) return;
      this.richUpgradeApplied = true;
      if (Objects.equals(this.article, upgraded)) return;
      this.replaceArticle(upgraded);
      if (this.refreshing) this.refreshChanged = true;
      // Keep current media/long-form content visible during the upgrade. If the latency baseline had
      // no media, publish the article's own lead image immediately while richer media resolves.
      if (this.media.photos().isEmpty()) {
         GeoMediaSet seeded = this.backend.seedFromArticle(this.article);
         if (seeded != null && (!seeded.photos().isEmpty() || !seeded.videos().isEmpty())) {
            this.media = seeded;
            this.mediaVersion++;
         }
      }
      // New successful results are merged in-place; a failed refresh never clears already decoded
      // photos or readable text.
      this.mediaRequest = this.backend.lookupMedia(this.latitude, this.longitude, this.article);
      this.requestExpansionIfNeeded();
   }

   private void ensureSecondaryRequests() {
      if (this.article == null) return;
      if (this.article.isPlaceInfo()) {
         this.mediaFinished = true;
         this.videoFinished = true;
         this.expansionFinished = true;
         return;
      }
      if (this.media.photos().isEmpty()) {
         this.media = this.backend.seedFromArticle(this.article);
         this.mediaVersion++;
      }
      if (this.mediaRequest == null && !this.mediaFinished) {
         this.mediaRequest = this.backend.lookupMedia(this.latitude, this.longitude, this.article);
      }
      // The full encyclopedia exists to show full content. Do not require a scroll gesture before
      // starting the article expansion request.
      this.requestExpansionIfNeeded();
   }

   private void collectSecondaryResults() {
      if (!this.mediaFinished && this.mediaRequest != null && this.mediaRequest.isDone()) {
         this.mediaFinished = true;
         try {
            GeoMediaSet fresh = this.mediaRequest.join();
            if (fresh != null && (!fresh.photos().isEmpty() || !fresh.videos().isEmpty())) {
               this.media = this.backend.mergeMedia(this.media, fresh);
               this.mediaVersion++;
            }
         } catch (RuntimeException ignored) {
            // Retain the last successful media set.
         }
      }
      if (!this.videoFinished && this.videoRequest != null && this.videoRequest.isDone()) {
         this.videoFinished = true;
         try {
            this.media = this.backend.mergeMedia(this.media, this.videoRequest.join());
            this.mediaVersion++;
         } catch (RuntimeException ignored) {}
         this.videoRequest = null;
      }
      if (!this.contextFinished && this.contextRequest != null && this.contextRequest.isDone()) {
         this.contextFinished = true;
         try {
            GeoContext fresh = this.contextRequest.join();
            if (fresh != null && !Objects.equals(this.context, fresh)) {
               this.context = fresh;
               if (this.refreshing) this.refreshChanged = true;
            }
         } catch (RuntimeException ignored) {
            if (this.refreshing) this.refreshFailed = true;
            else this.context = GeoContext.EMPTY;
         }
      }
      if (!this.expansionFinished && this.expansionRequest != null && this.expansionRequest.isDone()) {
         this.expansionFinished = true;
         try {
            GeoKnowledgeExpansion fresh = this.expansionRequest.join();
            if (fresh != null && !fresh.equals(GeoKnowledgeExpansion.EMPTY)) this.expansion = fresh;
         } catch (RuntimeException ignored) {
            // Retain the last successful long-form sections.
         }
         // Once long-form expansion has resolved, video metadata may be queried even when the
         // article is too short to produce >180 px of scroll range. Streaming still starts on Play.
         this.requestVideosIfNeeded();
      }
   }

   private void finishRefreshIfReady() {
      if (!this.refreshing || !this.articleLookupSettled() || !this.contextFinished) return;
      this.refreshing = false;
      this.refreshResult = this.refreshChanged ? RefreshResult.UPDATED
         : (this.refreshFailed ? RefreshResult.FAILED : RefreshResult.UNCHANGED);
      this.lastRefreshFinishedNanos = System.nanoTime();
   }

   private static boolean shouldReplaceArticle(GeoArticle current, GeoArticle candidate) {
      if (candidate == null || candidate.title().isBlank()) return false;
      if (current == null) return true;
      // A geographic fallback is useful as a first paint, but it must never replace a verified rich
      // article already on screen merely because a later provider timed out.
      if (!current.isPlaceInfo() && candidate.isPlaceInfo()) return false;
      return true;
   }

   private enum RefreshResult { NONE, UPDATED, UNCHANGED, FAILED }

   interface Backend {
      CompletableFuture<Optional<GeoArticle>> lookupArticle(double latitude, double longitude, String preferredTitle, GeoAdminLevel level);
      default CompletableFuture<Optional<GeoArticle>> lookupUpgrade(
         double latitude, double longitude, String preferredTitle, GeoAdminLevel level
      ) {
         return CompletableFuture.completedFuture(Optional.empty());
      }
      CompletableFuture<GeoContext> resolveContext(double latitude, double longitude, GeoAdminLevel level);
      GeoMediaSet seedFromArticle(GeoArticle article);
      CompletableFuture<GeoMediaSet> lookupMedia(double latitude, double longitude, GeoArticle article);
      CompletableFuture<GeoMediaSet> lookupVideos(double latitude, double longitude, GeoArticle article);
      CompletableFuture<GeoKnowledgeExpansion> lookupExpansion(GeoArticle article, double latitude, double longitude);
      GeoMediaSet mergeMedia(GeoMediaSet base, GeoMediaSet extra);
      void invalidate(double latitude, double longitude);
   }

   private enum ProductionBackend implements Backend {
      INSTANCE;

      @Override
      public CompletableFuture<Optional<GeoArticle>> lookupArticle(double latitude, double longitude, String preferredTitle, GeoAdminLevel level) {
         return GeoKnowledgeService.get().lookupWithFallback(latitude, longitude, preferredTitle, level);
      }

      @Override
      public CompletableFuture<Optional<GeoArticle>> lookupUpgrade(double latitude, double longitude, String preferredTitle, GeoAdminLevel level) {
         return GeoKnowledgeService.get().lookupRichUpgrade(latitude, longitude, preferredTitle, level);
      }

      @Override
      public CompletableFuture<GeoContext> resolveContext(double latitude, double longitude, GeoAdminLevel level) {
         return GeoContextService.get().resolve(latitude, longitude, level);
      }

      @Override
      public GeoMediaSet seedFromArticle(GeoArticle article) {
         return GeoMediaService.get().seedFromArticle(article);
      }

      @Override
      public CompletableFuture<GeoMediaSet> lookupMedia(double latitude, double longitude, GeoArticle article) {
         return GeoMediaService.get().lookup(latitude, longitude, article, false);
      }

      @Override
      public CompletableFuture<GeoMediaSet> lookupVideos(double latitude, double longitude, GeoArticle article) {
         return GeoMediaService.get().lookupVideos(latitude, longitude, article);
      }

      @Override
      public CompletableFuture<GeoKnowledgeExpansion> lookupExpansion(GeoArticle article, double latitude, double longitude) {
         return GeoKnowledgeExpansionService.get().lookup(article, latitude, longitude);
      }

      @Override
      public GeoMediaSet mergeMedia(GeoMediaSet base, GeoMediaSet extra) {
         return GeoMediaService.merge(base, extra);
      }

      @Override
      public void invalidate(double latitude, double longitude) {
         GeoKnowledgeService.get().invalidate(latitude, longitude);
         GeoMediaService.get().invalidate(latitude, longitude);
         GeoContextService.get().invalidate(latitude, longitude);
         GeoKnowledgeExpansionService.get().invalidate(latitude, longitude);
      }
   }
}
