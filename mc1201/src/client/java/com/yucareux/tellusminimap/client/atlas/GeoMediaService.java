package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.KnowledgePolicy;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.config.VideoDiscoveryMode;
import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;

/**
 * Session-shared geographic media facade.
 *
 * <p>Media discovery and media delivery are intentionally separate. Discovery can come from a
 * regional Atlas Gateway, AMap, Wikimedia, or the article itself; delivery URLs are converted to
 * direct+proxy candidates by {@link MediaUrlResolver}. This lets a region with restricted access
 * use a reachable gateway without forcing every other user through that gateway.</p>
 */
public final class GeoMediaService {
   private static final GeoMediaService INSTANCE = new GeoMediaService();
   private static final int MAX_CACHE = 96;
   private static final int MAX_PHOTOS = 6;
   private static final int MAX_VIDEOS = 4;

   private final Object lock = new Object();
   private final LinkedHashMap<String, CompletableFuture<GeoMediaSet>> cache = new LinkedHashMap<>(32, 0.75F, true);
   private final GeoMediaProvider regionalGateway = new AtlasGatewayMediaProvider(true);
   private final GeoMediaProvider globalGateway = new AtlasGatewayMediaProvider(false);
   private final GeoMediaProvider amap = new AMapMediaProvider();
   private final GeoMediaProvider baiduMaps = new BaiduMapMediaProvider();
   private final GeoMediaProvider wikimedia = new WikimediaMediaProvider();
   private final GeoMediaProvider openverse = new OpenverseMediaProvider();
   private final GeoMediaProvider youtube = new YouTubeVideoProvider();
   private final GeoMediaProvider externalVideoSearch = new ExternalVideoSearchProvider();

   private GeoMediaService() {}

   public static GeoMediaService get() { return INSTANCE; }

   public CompletableFuture<GeoMediaSet> lookup(double latitude, double longitude, GeoArticle article, boolean includeVideo) {
      String language = languageCode();
      KnowledgePolicy policy = ClientAtlasState.knowledgePolicy();
      String key = cacheKey(latitude, longitude, language, policy, article, includeVideo);
      CompletableFuture<GeoMediaSet> shared;
      synchronized (this.lock) {
         shared = this.cache.get(key);
         if (shared == null) {
            shared = this.lookupUncached(latitude, longitude, language, article, includeVideo)
               .exceptionally(error -> seed(article));
            this.cache.put(key, shared);
            trim(this.cache);
            CompletableFuture<GeoMediaSet> canonical = shared;
            canonical.whenComplete((result, error) -> {
               if (error != null || result == null || result.photos().isEmpty() && result.videos().isEmpty())
                  synchronized (this.lock) { this.cache.remove(key, canonical); }
            });
         }
      }
      return shared.thenApply(value -> value == null ? GeoMediaSet.EMPTY : value);
   }

   /**
    * Full-encyclopedia-only video metadata lookup. Photo-only regional providers are intentionally
    * skipped so scrolling toward the video section does not repeat AMap/Baidu photo traffic.
    */
   public CompletableFuture<GeoMediaSet> lookupVideos(double latitude, double longitude, GeoArticle article) {
      String language = languageCode();
      KnowledgePolicy policy = ClientAtlasState.knowledgePolicy();
      String key = "videos:" + cacheKey(latitude, longitude, language, policy, article, true);
      CompletableFuture<GeoMediaSet> shared;
      synchronized (this.lock) {
         shared = this.cache.get(key);
         if (shared == null) {
            shared = this.lookupVideosUncached(latitude, longitude, language, article)
               .exceptionally(error -> GeoMediaSet.EMPTY);
            this.cache.put(key, shared);
            trim(this.cache);
            CompletableFuture<GeoMediaSet> canonical = shared;
            canonical.whenComplete((result, error) -> {
               if (error != null || result == null || result.videos().isEmpty())
                  synchronized (this.lock) { this.cache.remove(key, canonical); }
            });
         }
      }
      return shared.thenApply(value -> value == null ? GeoMediaSet.EMPTY : value);
   }

   public GeoMediaSet seedFromArticle(GeoArticle article) { return seed(article); }

   public void invalidate(double latitude, double longitude) {
      int latCell = (int)Math.round(latitude * 500.0);
      int lonCell = (int)Math.round(longitude * 500.0);
      String needle = ":" + latCell + ":" + lonCell + ":";
      synchronized (this.lock) { this.cache.entrySet().removeIf(entry -> entry.getKey().contains(needle)); }
   }


   public void clearSession() {
      List<CompletableFuture<GeoMediaSet>> futures;
      synchronized (this.lock) {
         futures = new ArrayList<>(this.cache.values());
         this.cache.clear();
      }
      this.regionalGateway.cancelActiveRequests();
      this.globalGateway.cancelActiveRequests();
      this.amap.cancelActiveRequests();
      this.baiduMaps.cancelActiveRequests();
      this.wikimedia.cancelActiveRequests();
      this.openverse.cancelActiveRequests();
      this.youtube.cancelActiveRequests();
      this.externalVideoSearch.cancelActiveRequests();
      for (CompletableFuture<GeoMediaSet> future : futures) {
         if (future != null && !future.isDone()) future.cancel(true);
      }
      MediaUrlResolver.clearSession();
   }

   private CompletableFuture<GeoMediaSet> lookupUncached(
      double latitude, double longitude, String language, GeoArticle article, boolean includeVideo
   ) {
      GeoMediaSet base = seed(article);
      MediaProviderPolicy.LookupPlan plan = MediaProviderPolicy.lookup(
         CoordinateAdapters.isInsideChina(latitude, longitude),
         ClientConfig.configuredAtlasRegionalEndpoint(),
         ClientConfig.configuredAtlasGlobalEndpoint(),
         !ClientConfig.configuredAMapWebKey().isBlank(),
         !ClientConfig.configuredBaiduMapAk().isBlank(),
         !Boolean.getBoolean("tellusminimap.media.disableDirectWikimedia"),
         !Boolean.getBoolean("tellusminimap.media.disableOpenverse")
      );
      List<Supplier<CompletableFuture<GeoMediaSet>>> reusablePhotoSuppliers = suppliers(
         plan.reusableSequential(), latitude, longitude, language, article, includeVideo
      );
      List<Supplier<CompletableFuture<GeoMediaSet>>> localPhotoSuppliers = suppliers(
         plan.localParallel(), latitude, longitude, language, article, false
      );
      List<Supplier<CompletableFuture<GeoMediaSet>>> broadWebSuppliers = suppliers(
         plan.broadSequential(), latitude, longitude, language, article, includeVideo
      );

      // Preserve the established tier execution model: regional Gateway first, then global,
      // verified/reusable sources, local mainland-China providers in a small parallel batch,
      // and finally broad reusable-web fallback.
      CompletableFuture<GeoMediaSet> first = !plan.regionalGateway()
         ? CompletableFuture.completedFuture(base)
         : this.regionalGateway.find(latitude, longitude, language, article, includeVideo)
            .handle((value, error) -> merge(base, error == null ? value : GeoMediaSet.EMPTY));
      return first.thenCompose(current -> {
         if (MediaProviderPolicy.mediaSatisfied(current, includeVideo) || !plan.globalGateway()) {
            return CompletableFuture.completedFuture(current);
         }
         return this.globalGateway.find(latitude, longitude, language, article, includeVideo)
            .handle((value, error) -> merge(current, error == null ? value : GeoMediaSet.EMPTY));
      }).thenCompose(current -> {
         if (MediaProviderPolicy.mediaSatisfied(current, includeVideo) || reusablePhotoSuppliers.isEmpty()) {
            return CompletableFuture.completedFuture(current);
         }
         return collectSequential(current, reusablePhotoSuppliers, value -> MediaProviderPolicy.mediaSatisfied(value, includeVideo));
      }).thenCompose(current -> {
         if (MediaProviderPolicy.mediaSatisfied(current, includeVideo)) return CompletableFuture.completedFuture(current);
         return collectLazyBatch(localPhotoSuppliers).thenApply(local -> merge(current, local));
      }).thenCompose(current -> {
         if (MediaProviderPolicy.mediaSatisfied(current, includeVideo) || broadWebSuppliers.isEmpty()) {
            return CompletableFuture.completedFuture(current);
         }
         return collectSequential(current, broadWebSuppliers, value -> MediaProviderPolicy.mediaSatisfied(value, includeVideo));
      });
   }

   private CompletableFuture<GeoMediaSet> lookupVideosUncached(
      double latitude, double longitude, String language, GeoArticle article
   ) {
      VideoDiscoveryMode mode = ClientConfig.configuredVideoDiscoveryMode();
      if (mode == VideoDiscoveryMode.OFF || !MediaContentSafety.neutralTopic(article)) {
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
      if (mode == VideoDiscoveryMode.LINKS_ONLY) {
         return this.externalVideoSearch.find(latitude, longitude, language, article, true)
            .thenApply(value -> MediaContentSafety.filterVideos(value, article));
      }

      // An explicit YouTube mode gives the official API first refusal. SAFE_AUTO only uses it as
      // a global fallback; mainland-China AUTO avoids wasting time against a commonly unreachable
      // service and falls back to a Bilibili search link instead.
      if (mode == VideoDiscoveryMode.YOUTUBE_API && !ClientConfig.configuredYouTubeApiKey().isBlank()) {
         return this.youtube.find(latitude, longitude, language, article, true).thenCompose(found -> {
            GeoMediaSet safe = MediaContentSafety.filterVideos(found, article);
            if (!safe.videos().isEmpty()) return CompletableFuture.completedFuture(safe);
            return this.lookupOpenVideos(latitude, longitude, language, article).thenApply(value -> MediaContentSafety.filterVideos(value, article));
         });
      }

      return this.lookupOpenVideos(latitude, longitude, language, article).thenCompose(open -> {
         GeoMediaSet safeOpen = MediaContentSafety.filterVideos(open, article);
         if (!safeOpen.videos().isEmpty() || mode == VideoDiscoveryMode.OPEN_MEDIA_ONLY) {
            return CompletableFuture.completedFuture(safeOpen);
         }
         boolean mainland = CoordinateAdapters.isInsideChina(latitude, longitude);
         if (mode == VideoDiscoveryMode.SAFE_AUTO && !mainland && !ClientConfig.configuredYouTubeApiKey().isBlank()) {
            return this.youtube.find(latitude, longitude, language, article, true).thenCompose(found -> {
               GeoMediaSet safe = MediaContentSafety.filterVideos(found, article);
               if (!safe.videos().isEmpty()) return CompletableFuture.completedFuture(safe);
               return this.externalVideoSearch.find(latitude, longitude, language, article, true)
                  .thenApply(value -> MediaContentSafety.filterVideos(value, article));
            });
         }
         return this.externalVideoSearch.find(latitude, longitude, language, article, true)
            .thenApply(value -> MediaContentSafety.filterVideos(value, article));
      });
   }

   private CompletableFuture<GeoMediaSet> lookupOpenVideos(
      double latitude, double longitude, String language, GeoArticle article
   ) {
      MediaProviderPolicy.VideoPlan plan = MediaProviderPolicy.videos(
         ClientConfig.configuredAtlasRegionalEndpoint(),
         ClientConfig.configuredAtlasGlobalEndpoint(),
         !Boolean.getBoolean("tellusminimap.media.disableDirectWikimedia")
      );
      List<CompletableFuture<GeoMediaSet>> preferred = new ArrayList<>();
      if (plan.regionalGateway()) preferred.add(this.regionalGateway.find(latitude, longitude, language, article, true));
      List<Supplier<CompletableFuture<GeoMediaSet>>> secondary = suppliers(
         plan.secondarySequential(), latitude, longitude, language, article, true
      );
      return collect(preferred).thenCompose(first -> {
         GeoMediaSet videosOnly = onlyVideos(first);
         if (!videosOnly.videos().isEmpty() || secondary.isEmpty()) return CompletableFuture.completedFuture(videosOnly);
         return collectSequential(videosOnly, secondary, value -> !value.videos().isEmpty()).thenApply(GeoMediaService::onlyVideos);
      });
   }

   private List<Supplier<CompletableFuture<GeoMediaSet>>> suppliers(
      List<MediaProviderPolicy.Provider> providers,
      double latitude,
      double longitude,
      String language,
      GeoArticle article,
      boolean includeVideo
   ) {
      List<Supplier<CompletableFuture<GeoMediaSet>>> result = new ArrayList<>(providers.size());
      for (MediaProviderPolicy.Provider provider : providers) {
         result.add(switch (provider) {
            case REGIONAL_GATEWAY -> () -> this.regionalGateway.find(latitude, longitude, language, article, includeVideo);
            case GLOBAL_GATEWAY -> () -> this.globalGateway.find(latitude, longitude, language, article, includeVideo);
            case WIKIMEDIA -> () -> this.wikimedia.find(latitude, longitude, language, article, includeVideo);
            case AMAP -> () -> this.amap.find(latitude, longitude, language, article, includeVideo);
            case BAIDU_MAPS -> () -> this.baiduMaps.find(latitude, longitude, language, article, includeVideo);
            case OPENVERSE -> () -> this.openverse.find(latitude, longitude, language, article, includeVideo);
         });
      }
      return result;
   }

   private static GeoMediaSet onlyVideos(GeoMediaSet set) {
      if (set == null || set.videos().isEmpty()) return GeoMediaSet.EMPTY;
      return new GeoMediaSet(List.of(), set.videos());
   }

   private static CompletableFuture<GeoMediaSet> collect(List<CompletableFuture<GeoMediaSet>> futures) {
      if (futures.isEmpty()) return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      CompletableFuture<?>[] all = futures.toArray(CompletableFuture[]::new);
      return CompletableFuture.allOf(all).handle((unused, ignored) -> {
         GeoMediaSet result = GeoMediaSet.EMPTY;
         for (CompletableFuture<GeoMediaSet> future : futures) {
            try { result = merge(result, future.getNow(GeoMediaSet.EMPTY)); }
            catch (RuntimeException ignoredFailure) {}
         }
         return result;
      });
   }


   /** Start a small group of local providers only when that fallback tier is actually needed. */
   private static CompletableFuture<GeoMediaSet> collectLazyBatch(
      List<Supplier<CompletableFuture<GeoMediaSet>>> suppliers
   ) {
      if (suppliers == null || suppliers.isEmpty()) return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      List<CompletableFuture<GeoMediaSet>> started = new ArrayList<>(suppliers.size());
      for (Supplier<CompletableFuture<GeoMediaSet>> supplier : suppliers) {
         try {
            CompletableFuture<GeoMediaSet> future = supplier.get();
            if (future != null) started.add(future);
         } catch (RuntimeException ignored) {}
      }
      return collect(started);
   }


   /**
    * Start fallback providers one at a time and stop as soon as the current result is sufficient.
    * This is deliberately different from allOf(): a client whose regional gateway works should
    * never sit waiting for a blocked overseas API merely because that API was also configured.
    */
   private static CompletableFuture<GeoMediaSet> collectSequential(
      GeoMediaSet initial, List<Supplier<CompletableFuture<GeoMediaSet>>> suppliers, Predicate<GeoMediaSet> satisfied
   ) {
      CompletableFuture<GeoMediaSet> chain = CompletableFuture.completedFuture(initial == null ? GeoMediaSet.EMPTY : initial);
      for (Supplier<CompletableFuture<GeoMediaSet>> supplier : suppliers) {
         chain = chain.thenCompose(current -> {
            if (satisfied.test(current)) return CompletableFuture.completedFuture(current);
            try {
               CompletableFuture<GeoMediaSet> next = supplier.get();
               if (next == null) return CompletableFuture.completedFuture(current);
               return next.handle((value, error) -> error == null && value != null ? merge(current, value) : current);
            } catch (RuntimeException ignored) {
               return CompletableFuture.completedFuture(current);
            }
         });
      }
      return chain;
   }

   public static GeoMediaSet merge(GeoMediaSet... sets) {
      Map<String, GeoPhoto> photos = new LinkedHashMap<>();
      Map<String, GeoVideo> videos = new LinkedHashMap<>();
      if (sets != null) for (GeoMediaSet set : sets) {
         if (set == null) continue;
         for (GeoPhoto photo : set.photos()) {
            if (!GeoPhotoQuality.usable(photo)) continue;
            String key = mediaKey(photo.id(), photo.urls().isEmpty() ? "" : photo.urls().get(0));
            GeoPhoto old = photos.get(key);
            if (old == null || photo.confidence() > old.confidence()) photos.put(key, normalizeTransport(photo));
         }
         for (GeoVideo video : set.videos()) {
            if (video == null || (!video.playable() && video.sourceUrl().isBlank())) continue;
            String transport = video.playable() ? video.streamUrl() : video.sourceUrl();
            videos.putIfAbsent(mediaKey(video.id(), transport), video);
         }
      }
      List<GeoPhoto> photoList = new ArrayList<>(photos.values());
      photoList.sort(Comparator.comparingDouble(GeoPhoto::confidence).reversed()
         .thenComparingDouble(GeoPhoto::distanceMeters));
      if (photoList.size() > MAX_PHOTOS) photoList = new ArrayList<>(photoList.subList(0, MAX_PHOTOS));
      List<GeoVideo> videoList = new ArrayList<>(videos.values());
      if (videoList.size() > MAX_VIDEOS) videoList = new ArrayList<>(videoList.subList(0, MAX_VIDEOS));
      return new GeoMediaSet(photoList, videoList);
   }

   private static GeoPhoto normalizeTransport(GeoPhoto photo) {
      List<String> candidates = MediaUrlResolver.mergeCandidates(photo.urls());
      return new GeoPhoto(photo.id(), photo.caption(), photo.author(), photo.license(), photo.sourceName(),
         photo.sourceUrl(), photo.latitude(), photo.longitude(), photo.distanceMeters(), photo.confidence(), candidates);
   }

   private static GeoMediaSet seed(GeoArticle article) {
      if (!GeoPhotoQuality.usableLead(article)) return GeoMediaSet.EMPTY;
      GeoPhoto photo = new GeoPhoto(
         "lead:" + article.id(), article.imageCaption(), article.imageAuthor(), article.imageLicense(),
         article.sourceName(), article.sourceUrl(), article.latitude(), article.longitude(), article.matchDistanceMeters(),
         0.76, MediaUrlResolver.candidates(article.imageUrl())
      );
      return new GeoMediaSet(List.of(photo), List.of());
   }

   private static String cacheKey(double lat, double lon, String language,
      KnowledgePolicy policy, GeoArticle article, boolean video) {
      int latCell = (int)Math.round(lat * 500.0); // roughly 220 m north/south
      int lonCell = (int)Math.round(lon * 500.0);
      String articleId = article == null ? "" : article.id();
      String videoConfig = video ? ":" + ClientConfig.configuredVideoDiscoveryMode().name()
         + ":neutral=" + ClientConfig.neutralMediaFilterEnabled()
         + ":youtube=" + !ClientConfig.configuredYouTubeApiKey().isBlank() : "";
      return policy + ":" + language + ":" + latCell + ":" + lonCell + ":" + articleId + ":" + video + videoConfig;
   }

   private static String mediaKey(String id, String url) {
      String safeId = Objects.requireNonNullElse(id, "").trim();
      if (!safeId.isBlank()) return safeId.toLowerCase(Locale.ROOT);
      String safeUrl = Objects.requireNonNullElse(url, "").trim();
      try {
         URI uri = URI.create(safeUrl);
         return Objects.requireNonNullElse(uri.getHost(), "") + Objects.requireNonNullElse(uri.getPath(), "");
      } catch (RuntimeException ignored) { return safeUrl; }
   }

   private static String languageCode() {
      Minecraft minecraft = Minecraft.getInstance();
      String value = minecraft != null && minecraft.getLanguageManager() != null
         ? minecraft.getLanguageManager().getSelected() : "en_us";
      if (value == null || value.isBlank()) return "en";
      return value.replace('_', '-');
   }

   private static <K, V> void trim(LinkedHashMap<K, V> map) {
      while (map.size() > MAX_CACHE) {
         var iterator = map.entrySet().iterator();
         if (!iterator.hasNext()) return;
         iterator.next(); iterator.remove();
      }
   }
}
