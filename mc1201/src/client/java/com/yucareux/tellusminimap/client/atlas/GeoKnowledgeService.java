package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.config.KnowledgePolicy;
import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import com.yucareux.tellusminimap.client.geo.CanonicalPlace;
import com.yucareux.tellusminimap.client.geo.PlaceAliasResolver;
import com.yucareux.tellusminimap.client.geo.PlaceIdentityStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;

/** Geographic-knowledge facade with bounded per-session caches and quality-aware provider fallback. */
public final class GeoKnowledgeService {
   private static final GeoKnowledgeService INSTANCE = new GeoKnowledgeService();
   private static final int MAX_CACHE_ENTRIES = 128;

   private final Object cacheLock = new Object();
   private final LinkedHashMap<String, CompletableFuture<Optional<GeoArticle>>> richCache = new LinkedHashMap<>(32, 0.75F, true);
   private final LinkedHashMap<String, CompletableFuture<Optional<GeoArticle>>> finalCache = new LinkedHashMap<>(32, 0.75F, true);
   /** Rich request paired with a final-cache entry so UI fallbacks can upgrade in place later. */
   private final LinkedHashMap<String, CompletableFuture<Optional<GeoArticle>>> upgradeCache = new LinkedHashMap<>(32, 0.75F, true);

   private final GeoKnowledgeProvider globalGateway = new AtlasGatewayKnowledgeProvider(false);
   private final GeoKnowledgeProvider regionalGateway = new AtlasGatewayKnowledgeProvider(true);
   private final BaiduBaikeKnowledgeProvider baidu = new BaiduBaikeKnowledgeProvider();
   private final WikimediaKnowledgeProvider wiki = new WikimediaKnowledgeProvider();
   private final PlaceInfoKnowledgeProvider placeInfo = new PlaceInfoKnowledgeProvider();

   private GeoKnowledgeService() {}

   public static GeoKnowledgeService get() { return INSTANCE; }

   /** Rich-source lookup only. HUD place-name recovery must not call this service. */
   public CompletableFuture<Optional<GeoArticle>> lookup(double latitude, double longitude) {
      String language = languageCode();
      KnowledgePolicy policy = ClientAtlasState.knowledgePolicy();
      return detached(this.lookupRichCached(latitude, longitude, language, policy));
   }

   /** Online encyclopedia lookup at the shared encyclopedia admin level. */
   public CompletableFuture<Optional<GeoArticle>> lookupWithFallback(double latitude, double longitude) {
      return this.lookupWithFallback(latitude, longitude, "", ClientAtlasState.adminLevel());
   }

   public CompletableFuture<Optional<GeoArticle>> lookupWithFallback(
      double latitude, double longitude, String preferredTitle
   ) {
      return this.lookupWithFallback(latitude, longitude, preferredTitle, ClientAtlasState.adminLevel());
   }

   /** Explicit-level overload used by the synchronized compact/full encyclopedia UI. */
   public CompletableFuture<Optional<GeoArticle>> lookupWithFallback(
      double latitude, double longitude, String preferredTitle, GeoAdminLevel adminLevel
   ) {
      String language = languageCode();
      KnowledgePolicy policy = ClientAtlasState.knowledgePolicy();
      GeoAdminLevel level = adminLevel == null ? GeoAdminLevel.ADMIN3 : adminLevel;
      String title = cleanTitle(preferredTitle);
      String key = finalKey(title, level, policy, language, latitude, longitude);
      CompletableFuture<Optional<GeoArticle>> shared;
      synchronized (this.cacheLock) {
         shared = this.finalCache.get(key);
         if (shared == null) {
            long richGraceMs = policy == KnowledgePolicy.LOW_LATENCY ? 850L : 1200L;
            PersistentKnowledgeCache.Match persisted = PersistentKnowledgeCache.INSTANCE.get(key);
            CompletableFuture<Optional<GeoArticle>> primary =
               this.lookupWithFallbackUncached(latitude, longitude, language, policy, title, level);
            putBounded(this.upgradeCache, key, primary);
            CompletableFuture<Optional<GeoArticle>> upgradeCanonical = primary;
            upgradeCanonical.whenComplete((result, error) -> {
               if (error != null || result == null || result.isEmpty()) {
                  synchronized (this.cacheLock) { this.upgradeCache.remove(key, upgradeCanonical); }
               }
            });

            if (persisted != null) {
               // Stale-while-revalidate: a previously successful online article paints immediately,
               // while the normal provider plan above keeps running and can upgrade it in place.
               shared = CompletableFuture.completedFuture(Optional.of(persisted.article()));
            } else {
               // Start geographic fallback in parallel. A verified rich article still wins immediately,
               // but a blocked encyclopedia/provider stack no longer makes the player wait 12+ seconds
               // before receiving explicitly-labelled Place Information.
               CompletableFuture<Optional<GeoArticle>> placeBaseline = this.placeInfo
                  .findNearest(latitude, longitude, language, level);
               placeBaseline = timeoutView(placeBaseline, Optional.empty(), 1400L)
                  .exceptionally(error -> Optional.empty());
               shared = preferPrimaryWithin(primary, placeBaseline, richGraceMs);
            }

            putBounded(this.finalCache, key, shared);
            CompletableFuture<Optional<GeoArticle>> canonical = shared;
            canonical.whenComplete((result, error) -> {
               if (error != null || result == null || result.isEmpty()) {
                  synchronized (this.cacheLock) { this.finalCache.remove(key, canonical); }
               }
            });
            // If the player received Place Information or a remembered article while providers were
            // slow, let the original rich request keep running. A later verified article upgrades both
            // the session cache and the bounded on-disk successful-result cache.
            primary.thenAccept(late -> {
               if (late == null || late.isEmpty() || late.get().isPlaceInfo()) return;
               PersistentKnowledgeCache.INSTANCE.put(key, late.get());
               synchronized (this.cacheLock) {
                  if (this.finalCache.get(key) == canonical) {
                     this.finalCache.put(key, CompletableFuture.completedFuture(late));
                  }
               }
            });
         }
      }
      return detached(shared);
   }


   /**
    * Returns the still-running verified encyclopedia request paired with a Place Information fallback.
    * This is intentionally separate from {@link #lookupWithFallback}: a CompletableFuture can only
    * complete once, while compact/full encyclopedia UIs need to replace an already rendered
    * Place Information card when a slower identity-verified article arrives.
    */
   public CompletableFuture<Optional<GeoArticle>> lookupRichUpgrade(
      double latitude, double longitude, String preferredTitle, GeoAdminLevel adminLevel
   ) {
      String language = languageCode();
      KnowledgePolicy policy = ClientAtlasState.knowledgePolicy();
      GeoAdminLevel level = adminLevel == null ? GeoAdminLevel.ADMIN3 : adminLevel;
      String title = cleanTitle(preferredTitle);
      String cacheKey = finalKey(title, level, policy, language, latitude, longitude);

      CompletableFuture<Optional<GeoArticle>> upgrade;
      synchronized (this.cacheLock) { upgrade = this.upgradeCache.get(cacheKey); }
      if (upgrade == null) {
         // Ensure the paired final lookup exists. If it was already upgraded, return that rich value.
         CompletableFuture<Optional<GeoArticle>> current = this.lookupWithFallback(latitude, longitude, title, level);
         synchronized (this.cacheLock) { upgrade = this.upgradeCache.get(cacheKey); }
         if (upgrade == null) {
            return current.thenApply(value -> value == null ? Optional.empty()
               : value.filter(article -> !article.isPlaceInfo()));
         }
      }
      return detached(upgrade).thenApply(value -> value == null ? Optional.empty()
         : value.filter(article -> !article.isPlaceInfo()));
   }

   /** Invalidate cached knowledge for one map position without disturbing unrelated lookups. */
   public void invalidate(double latitude, double longitude) {
      String suffix = String.format(Locale.ROOT, ":%.4f:%.4f", latitude, longitude);
      synchronized (this.cacheLock) {
         this.richCache.entrySet().removeIf(entry -> entry.getKey().endsWith(suffix));
         this.finalCache.entrySet().removeIf(entry -> entry.getKey().endsWith(suffix));
         this.upgradeCache.entrySet().removeIf(entry -> entry.getKey().endsWith(suffix));
      }
      PersistentKnowledgeCache.INSTANCE.invalidateCoordinates(latitude, longitude);
   }

   /** Player-visible cache maintenance; this clears only remembered successful online articles. */
   public void clearPersistentCache() { PersistentKnowledgeCache.INSTANCE.clear(); }

   public int persistentCacheEntries() { return PersistentKnowledgeCache.INSTANCE.size(); }

   /** Compatibility entry point for callers that historically used Knowledge as the Atlas session owner. */
   public void clearSession() {
      AtlasSession.get().clearSession();
   }

   /** Clears only this service's caches/providers; AtlasSession owns cross-service lifecycle. */
   void clearLocalSession() {
      List<CompletableFuture<Optional<GeoArticle>>> detachedFutures = new ArrayList<>();
      synchronized (this.cacheLock) {
         detachedFutures.addAll(this.richCache.values());
         detachedFutures.addAll(this.finalCache.values());
         detachedFutures.addAll(this.upgradeCache.values());
         this.richCache.clear();
         this.finalCache.clear();
         this.upgradeCache.clear();
      }
      this.globalGateway.cancelActiveRequests();
      this.regionalGateway.cancelActiveRequests();
      this.baidu.cancelActiveRequests();
      this.wiki.cancelActiveRequests();
      this.placeInfo.cancelActiveRequests();
      for (CompletableFuture<Optional<GeoArticle>> future : detachedFutures) {
         if (future != null && !future.isDone()) future.cancel(true);
      }
   }

   private CompletableFuture<Optional<GeoArticle>> lookupRichCached(
      double latitude,
      double longitude,
      String language,
      KnowledgePolicy policy
   ) {
      String key = key("rich", policy, language, latitude, longitude);
      synchronized (this.cacheLock) {
         CompletableFuture<Optional<GeoArticle>> cached = this.richCache.get(key);
         if (cached != null) return cached;
         CompletableFuture<Optional<GeoArticle>> future = this.lookupUncached(latitude, longitude, language, policy);
         putBounded(this.richCache, key, future);
         future.whenComplete((result, error) -> {
            if (error != null || result == null || result.isEmpty()) {
               synchronized (this.cacheLock) { this.richCache.remove(key, future); }
            }
         });
         return future;
      }
   }

   private CompletableFuture<Optional<GeoArticle>> lookupWithFallbackUncached(
      double latitude,
      double longitude,
      String language,
      KnowledgePolicy policy,
      String preferredTitle,
      GeoAdminLevel adminLevel
   ) {
      GeoAdminLevel level = adminLevel == null ? GeoAdminLevel.ADMIN3 : adminLevel;

      // Resolve place identity exclusively through online services. A selected administrative scope
      // is then used to query online encyclopedia providers. No packaged place, reverse-geocode
      // article, or nearby POI is allowed to become the encyclopedia fallback.
      CompletableFuture<GeoContext> contextFuture = timeoutView(
         GeoContextService.get().resolve(latitude, longitude, level), GeoContext.EMPTY,
         policy == KnowledgePolicy.LOW_LATENCY ? 1200L : 1700L
      )
         .exceptionally(error -> GeoContext.EMPTY);

      CompletableFuture<Optional<GeoArticle>> scoped = contextFuture.thenCompose(context ->
         this.lookupContextTitles(context, level, latitude, longitude, language, policy)
      ).exceptionally(error -> Optional.empty());

      CompletableFuture<Optional<GeoArticle>> explicit = preferredTitle.isBlank()
         ? CompletableFuture.completedFuture(Optional.empty())
         : contextFuture.thenCompose(context -> {
               GeoAdminLevel effective = effectiveLevel(context, level);
               return timeoutView(
                  this.lookupByTitleContextualUncached(preferredTitle, latitude, longitude, language, policy, context, effective),
                  Optional.empty(), policy == KnowledgePolicy.LOW_LATENCY ? 1800L : 3200L
               );
            })
            .exceptionally(error -> Optional.empty());

      // Search/navigation titles still receive first chance because they came from an explicit user
      // selection. If they fail, use the online administrative context. If both fail, return empty.
      return preferredTitle.isBlank()
         ? scoped
         : preferPrimaryWithin(explicit, scoped, policy == KnowledgePolicy.LOW_LATENCY ? 950L : 1400L);
   }

   private CompletableFuture<Optional<GeoArticle>> lookupContextTitles(
      GeoContext context, GeoAdminLevel level, double latitude, double longitude, String language, KnowledgePolicy policy
   ) {
      if (context == null) return CompletableFuture.completedFuture(Optional.empty());
      GeoAdminLevel effective = effectiveLevel(context, level);
      List<GeoAdminLevel> levels = encyclopediaFallbackLevels(context, effective);
      return this.lookupContextLevelAt(levels, 0, latitude, longitude, language, policy, context);
   }

   /** Phase27-style hierarchy fallback, but each parent is still checked by Phase45 identity gates. */
   private static List<GeoAdminLevel> encyclopediaFallbackLevels(GeoContext context, GeoAdminLevel start) {
      if (context == null) return List.of();
      if (context.water()) return List.of(GeoAdminLevel.COUNTRY);
      GeoAdminLevel effective = start == null ? GeoAdminLevel.ADMIN3 : start;
      List<GeoAdminLevel> levels = new ArrayList<>();
      for (int i = effective.ordinal(); i >= GeoAdminLevel.COUNTRY.ordinal(); i--) {
         GeoAdminLevel candidate = GeoAdminLevel.values()[i];
         if (!context.titleFor(candidate).isBlank()) levels.add(candidate);
      }
      return List.copyOf(levels);
   }

   private CompletableFuture<Optional<GeoArticle>> lookupContextLevelAt(
      List<GeoAdminLevel> levels, int index, double latitude, double longitude, String language, KnowledgePolicy policy,
      GeoContext context
   ) {
      if (levels == null || index >= levels.size()) return CompletableFuture.completedFuture(Optional.empty());
      GeoAdminLevel candidateLevel = levels.get(index);
      List<String> titles = candidateLevel == GeoAdminLevel.COUNTRY
         ? context.countryTitles() : context.encyclopediaTitles(candidateLevel);
      if (titles.isEmpty()) {
         return this.lookupContextLevelAt(levels, index + 1, latitude, longitude, language, policy, context);
      }
      return this.lookupContextTitleAt(titles, 0, latitude, longitude, language, policy, context, candidateLevel)
         .thenCompose(value -> value.isPresent() ? CompletableFuture.completedFuture(value)
            : this.lookupContextLevelAt(levels, index + 1, latitude, longitude, language, policy, context));
   }

   private static GeoAdminLevel effectiveLevel(GeoContext context, GeoAdminLevel requested) {
      GeoAdminLevel desired = requested == null ? GeoAdminLevel.ADMIN3 : requested;
      if (context == null || context.water()) return context != null && context.water() ? GeoAdminLevel.COUNTRY : desired;
      return context.nearestAvailable(desired);
   }

   private CompletableFuture<Optional<GeoArticle>> lookupContextTitleAt(
      List<String> titles, int index, double latitude, double longitude, String language, KnowledgePolicy policy,
      GeoContext context, GeoAdminLevel level
   ) {
      if (index >= titles.size()) return CompletableFuture.completedFuture(Optional.empty());
      String requested = titles.get(index);
      return this.lookupByTitleContextualUncached(requested, latitude, longitude, language, policy, context, level)
         .handle((value, error) -> error == null && value != null ? value : Optional.<GeoArticle>empty())
         .thenCompose(value -> value.isPresent() ? CompletableFuture.completedFuture(value)
            : this.lookupContextTitleAt(titles, index + 1, latitude, longitude, language, policy, context, level));
   }

   private CompletableFuture<Optional<GeoArticle>> lookupByTitleUncached(
      String title,
      double latitude,
      double longitude,
      String language,
      KnowledgePolicy policy
   ) {
      boolean china = CoordinateAdapters.isInsideChina(latitude, longitude);
      boolean chinese = language != null && language.toLowerCase(Locale.ROOT).startsWith("zh");
      List<KnowledgeProviderPolicy.Provider> plan = KnowledgeProviderPolicy.byTitle(policy, china, chinese);
      List<Supplier<CompletableFuture<Optional<GeoArticle>>>> suppliers = new ArrayList<>(plan.size());
      for (KnowledgeProviderPolicy.Provider provider : plan) {
         if (!providerEnabled(provider)) continue;
         suppliers.add(() -> this.lookupProviderTitleCandidates(
            provider, providerTitleCandidates(provider, title, latitude, longitude, language), 0,
            latitude, longitude, language, null, null
         ));
      }
      return chain(suppliers, policy == KnowledgePolicy.LOW_LATENCY ? 750L : 1100L);
   }

   private CompletableFuture<Optional<GeoArticle>> lookupByTitleContextualUncached(
      String title,
      double latitude,
      double longitude,
      String language,
      KnowledgePolicy policy,
      GeoContext context,
      GeoAdminLevel level
   ) {
      boolean china = CoordinateAdapters.isInsideChina(latitude, longitude);
      boolean chinese = language != null && language.toLowerCase(Locale.ROOT).startsWith("zh");
      List<KnowledgeProviderPolicy.Provider> plan = KnowledgeProviderPolicy.byTitle(policy, china, chinese);
      List<Supplier<CompletableFuture<Optional<GeoArticle>>>> suppliers = new ArrayList<>(plan.size());
      for (KnowledgeProviderPolicy.Provider provider : plan) {
         if (!providerEnabled(provider)) continue;
         suppliers.add(() -> this.lookupProviderTitleCandidates(
            provider, providerTitleCandidates(provider, title, latitude, longitude, language), 0,
            latitude, longitude, language, context, level
         ));
      }
      return chain(suppliers, policy == KnowledgePolicy.LOW_LATENCY ? 750L : 1100L);
   }

   /**
    * Provider-specific alias chain. A foreign place may therefore use a reliable Chinese label for
    * Baidu while Wikimedia can prefer the current-language/local/English labels. No label is ever
    * machine-translated here; all aliases originate in the shared CanonicalPlace identity.
    */
   private static List<String> providerTitleCandidates(
      KnowledgeProviderPolicy.Provider provider, String requested, double latitude, double longitude, String language
   ) {
      java.util.LinkedHashSet<String> titles = new java.util.LinkedHashSet<>();
      String safe = cleanTitle(requested);
      if (!safe.isBlank()) titles.add(safe);
      PlaceIdentityStore.CanonicalMatch match = PlaceIdentityStore.get().canonicalNearest(latitude, longitude, language, 5.0);
      CanonicalPlace place = match == null ? null : match.place();
      if (place != null) {
         PlaceAliasResolver.Target target = switch (provider) {
            case BAIDU -> PlaceAliasResolver.Target.BAIDU;
            case WIKIMEDIA -> PlaceAliasResolver.Target.WIKIMEDIA;
            default -> PlaceAliasResolver.Target.CURRENT_LANGUAGE;
         };
         titles.addAll(PlaceAliasResolver.queries(place, target, language));
      }
      return List.copyOf(titles);
   }

   private CompletableFuture<Optional<GeoArticle>> lookupProviderTitleCandidates(
      KnowledgeProviderPolicy.Provider provider, List<String> titles, int index,
      double latitude, double longitude, String language, GeoContext context, GeoAdminLevel level
   ) {
      if (titles == null || index >= titles.size()) return CompletableFuture.completedFuture(Optional.empty());
      String candidate = titles.get(index);
      CompletableFuture<Optional<GeoArticle>> raw = switch (provider) {
         case BAIDU -> this.baidu.findByTitle(candidate, latitude, longitude, language);
         case REGIONAL_GATEWAY -> exactTitleOnly(this.regionalGateway.findNearest(latitude, longitude, language), candidate);
         case GLOBAL_GATEWAY -> exactTitleOnly(this.globalGateway.findNearest(latitude, longitude, language), candidate);
         case WIKIMEDIA -> this.wiki.findByTitle(candidate, latitude, longitude, language);
      };
      return raw.handle((value, error) -> error == null && value != null ? value : Optional.<GeoArticle>empty())
         .thenCompose(value -> {
            Optional<GeoArticle> accepted = value;
            if (accepted.isPresent() && context != null) {
               accepted = accepted.filter(article -> contextCompatible(article, context, level, candidate));
            }
            return accepted.isPresent() ? CompletableFuture.completedFuture(accepted)
               : this.lookupProviderTitleCandidates(provider, titles, index + 1, latitude, longitude, language, context, level);
         });
   }

   private CompletableFuture<Optional<GeoArticle>> lookupUncached(
      double latitude,
      double longitude,
      String language,
      KnowledgePolicy policy
   ) {
      boolean china = CoordinateAdapters.isInsideChina(latitude, longitude);
      boolean chinese = language != null && language.toLowerCase(Locale.ROOT).startsWith("zh");
      List<KnowledgeProviderPolicy.Provider> plan = KnowledgeProviderPolicy.nearest(policy, china, chinese);
      List<Supplier<CompletableFuture<Optional<GeoArticle>>>> suppliers = new ArrayList<>(plan.size());
      for (KnowledgeProviderPolicy.Provider provider : plan) {
         if (!providerEnabled(provider)) continue;
         suppliers.add(switch (provider) {
            case REGIONAL_GATEWAY -> () -> this.regionalGateway.findNearest(latitude, longitude, language);
            case GLOBAL_GATEWAY -> () -> this.globalGateway.findNearest(latitude, longitude, language);
            case BAIDU -> () -> this.baidu.findNearest(latitude, longitude, language);
            case WIKIMEDIA -> () -> this.wiki.findNearest(latitude, longitude, language);
         });
      }
      return chain(suppliers, policy == KnowledgePolicy.LOW_LATENCY ? 700L : 1000L);
   }

   private static boolean providerEnabled(KnowledgeProviderPolicy.Provider provider) {
      return switch (provider) {
         case WIKIMEDIA -> ClientConfig.knowledgeSourceEnabled("wikimedia");
         case BAIDU -> ClientConfig.knowledgeSourceEnabled("baidu");
         case GLOBAL_GATEWAY -> ClientConfig.knowledgeSourceEnabled("atlas_global");
         case REGIONAL_GATEWAY -> ClientConfig.knowledgeSourceEnabled("atlas_regional");
      };
   }

   private static CompletableFuture<Optional<GeoArticle>> chain(
      List<Supplier<CompletableFuture<Optional<GeoArticle>>>> suppliers, long firstPaintMs
   ) {
      if (suppliers == null || suppliers.isEmpty()) return CompletableFuture.completedFuture(Optional.empty());

      // TM51 treats provider order as a preference, not a reason to hold a ready article off-screen.
      // All providers start together; the first identity-checked rich article paints immediately.
      // If no rich result is ready inside the short first-paint budget, return the best completed
      // result and let the paired upgrade future continue in the background.
      List<CompletableFuture<Optional<GeoArticle>>> running = new ArrayList<>(suppliers.size());
      for (Supplier<CompletableFuture<Optional<GeoArticle>>> supplier : suppliers) {
         CompletableFuture<Optional<GeoArticle>> current;
         try { current = supplier.get(); }
         catch (RuntimeException error) { current = CompletableFuture.completedFuture(Optional.empty()); }
         if (current == null) current = CompletableFuture.completedFuture(Optional.empty());
         running.add(detached(current).exceptionally(error -> Optional.empty()));
      }

      CompletableFuture<Optional<GeoArticle>> first = new CompletableFuture<>();
      for (CompletableFuture<Optional<GeoArticle>> future : running) {
         future.thenAccept(value -> {
            Optional<GeoArticle> safe = value == null ? Optional.empty() : value;
            if (safe.isPresent() && isUsableRichArticle(safe.get())) first.complete(safe);
         });
      }

      CompletableFuture.allOf(running.toArray(CompletableFuture[]::new)).thenRun(() ->
         first.complete(bestCompleted(running))
      );
      CompletableFuture.delayedExecutor(Math.max(250L, firstPaintMs), TimeUnit.MILLISECONDS).execute(() ->
         bestCompleted(running).ifPresent(article -> first.complete(Optional.of(article)))
      );
      return first;
   }

   private static Optional<GeoArticle> bestCompleted(List<CompletableFuture<Optional<GeoArticle>>> running) {
      Optional<GeoArticle> best = Optional.empty();
      for (CompletableFuture<Optional<GeoArticle>> future : running) {
         if (!future.isDone() || future.isCompletedExceptionally() || future.isCancelled()) continue;
         Optional<GeoArticle> value = future.getNow(Optional.empty());
         best = better(best, value == null ? Optional.empty() : value);
      }
      return best;
   }

   private static CompletableFuture<Optional<GeoArticle>> preferPrimaryWithin(
      CompletableFuture<Optional<GeoArticle>> primary,
      CompletableFuture<Optional<GeoArticle>> baseline,
      long graceMs
   ) {
      CompletableFuture<Optional<GeoArticle>> safePrimary = detached(primary)
         .completeOnTimeout(Optional.empty(), Math.max(250L, graceMs), TimeUnit.MILLISECONDS)
         .exceptionally(error -> Optional.empty());
      CompletableFuture<Optional<GeoArticle>> safeBaseline = detached(baseline)
         .exceptionally(error -> Optional.empty());

      // Return a successful primary immediately.  Baseline starts in parallel and is awaited only
      // after primary fails or exceeds its grace period; do not use thenCombine(), which needlessly
      // holds a ready rich article until the slower fallback has also completed.
      return safePrimary.thenCompose(rich ->
         rich != null && rich.isPresent()
            ? CompletableFuture.completedFuture(rich)
            : safeBaseline
      );
   }

   private static Optional<GeoArticle> better(Optional<GeoArticle> left, Optional<GeoArticle> right) {
      if (left == null || left.isEmpty()) return right == null ? Optional.empty() : right;
      if (right == null || right.isEmpty()) return left;
      return qualityScore(right.get()) > qualityScore(left.get()) ? right : left;
   }

   /**
    * A nearby-only Gateway is allowed in a title lookup only when it actually resolved the same
    * title. Otherwise an unrelated nearby landmark could replace the entity explicitly selected
    * by the user. The ordinary coordinate lookup still remains available as the next fallback tier.
    */
   private static CompletableFuture<Optional<GeoArticle>> exactTitleOnly(
      CompletableFuture<Optional<GeoArticle>> future, String requestedTitle
   ) {
      if (future == null) return CompletableFuture.completedFuture(Optional.empty());
      String requested = normalizedTitle(requestedTitle);
      return future.thenApply(value -> {
         if (value == null || value.isEmpty() || requested.isBlank()) return Optional.empty();
         return requested.equals(normalizedTitle(value.get().title())) ? value : Optional.empty();
      });
   }

   private static boolean contextCompatible(GeoArticle article, GeoContext context, GeoAdminLevel level, String requested) {
      if (article == null || context == null) return false;
      GeoAdminLevel effective = context.water() ? GeoAdminLevel.COUNTRY : (level == null ? GeoAdminLevel.ADMIN3 : level);
      String selected = context.water()
         ? (!context.sea().isBlank() ? context.sea() : context.ocean())
         : context.titleFor(effective);
      String leaf = normalizedTitle(selected);
      if (leaf.isBlank()) return false;

      String articleTitle = normalizedTitle(article.title());
      String requestedNormalized = normalizedTitle(requested);
      if (articleTitle.isBlank()) return false;

      // Country identity is stricter than a generic leaf-prefix match: "Georgia" must never accept
      // "Georgia (U.S. state)". A conventional explicit "(country)" qualifier is accepted.
      if (effective == GeoAdminLevel.COUNTRY && !context.water()) {
         return countryTitleCompatible(selected, article.title());
      }

      boolean titleMatchesLeaf = articleTitle.equals(leaf) || articleTitle.startsWith(leaf) || articleTitle.endsWith(leaf);
      boolean requestedMatches = GeoTitleAliases.requestedCanResolveTo(requested, article.title());
      if (!titleMatchesLeaf && !requestedMatches) return false;

      // For local/admin entities, the closest available parent is identity evidence. A provider
      // without coordinates must prove that parent in its returned title/description/summary; the
      // fact that our request string contained the parent is not evidence about the returned page.
      List<String> parents = context.water() ? List.of() : context.parentTitlesFor(effective);
      String strongestParent = "";
      for (int i = parents.size() - 1; i >= 0; i--) {
         String token = normalizedTitle(parents.get(i));
         if (!token.isBlank()) { strongestParent = token; break; }
      }
      String body = normalizedTitle(article.title() + " " + article.description() + " " + article.summary());
      if (!strongestParent.isBlank() && body.contains(strongestParent)) return true;

      if (!Double.isFinite(article.matchDistanceMeters())) {
         if (!strongestParent.isBlank()) return false;
         boolean strictLeafMatch = leaf.equals(articleTitle);
         boolean strictRequestedMatch = !requestedNormalized.isBlank() && requestedNormalized.equals(articleTitle);
         return strictLeafMatch || strictRequestedMatch;
      }
      return article.matchDistanceMeters() <= contextTitleRadiusMeters(context, effective);
   }

   private static boolean countryTitleCompatible(String country, String articleTitle) {
      String expected = normalizedTitle(country);
      String actual = normalizedTitle(articleTitle);
      if (expected.isBlank() || actual.isBlank()) return false;
      if (expected.equals(actual)) return true;
      String raw = cleanTitle(articleTitle).toLowerCase(Locale.ROOT);
      boolean countryQualifier = raw.contains("(country)") || raw.contains("（country）")
         || raw.contains("(国家)") || raw.contains("（国家）") || raw.contains("(國家)") || raw.contains("（國家）");
      return countryQualifier && (actual.equals(expected + "country")
         || actual.equals(expected + "国家") || actual.equals(expected + "國家"));
   }

   private static double contextTitleRadiusMeters(GeoContext context, GeoAdminLevel level) {
      if (context != null && context.water()) return GeoKnowledgeMatchPolicy.nearbyRadiusMeters(context);
      GeoAdminLevel effective = level == null ? GeoAdminLevel.ADMIN3 : level;
      return switch (effective) {
         case COUNTRY -> Double.POSITIVE_INFINITY;
         case ADMIN1 -> 80000.0;
         case ADMIN2 -> 50000.0;
         case ADMIN3 -> 30000.0;
         case TOWN -> 12000.0;
         case VILLAGE -> 6000.0;
      };
   }

   private static boolean isUsableRichArticle(GeoArticle article) {
      if (article == null || article.title().isBlank()) return false;
      int body = article.summary().trim().length() + article.description().trim().length();
      return body >= 80 || article.facts().size() >= 2 || (article.hasImage() && body >= 40);
   }

   private static int qualityScore(GeoArticle article) {
      if (article == null) return 0;
      int body = Math.min(2400, article.summary().trim().length() + article.description().trim().length());
      return (article.title().isBlank() ? 0 : 80) + body + Math.min(6, article.facts().size()) * 80 + (article.hasImage() ? 180 : 0);
   }

   private static <T> CompletableFuture<T> detached(CompletableFuture<T> shared) {
      return shared.thenApply(value -> value);
   }

   /** A timeout view must never complete or cancel the shared provider future it observes. */
   private static <T> CompletableFuture<T> timeoutView(CompletableFuture<T> shared, T fallback, long timeoutMs) {
      return detached(shared).completeOnTimeout(fallback, Math.max(1L, timeoutMs), TimeUnit.MILLISECONDS);
   }

   private static void putBounded(
      LinkedHashMap<String, CompletableFuture<Optional<GeoArticle>>> target,
      String key,
      CompletableFuture<Optional<GeoArticle>> future
   ) {
      target.put(key, future);
      while (target.size() > MAX_CACHE_ENTRIES) {
         Map.Entry<String, CompletableFuture<Optional<GeoArticle>>> eldest = target.entrySet().iterator().next();
         target.remove(eldest.getKey());
      }
   }

   private static String finalKey(
      String title, GeoAdminLevel level, KnowledgePolicy policy, String language, double latitude, double longitude
   ) {
      String kind = (title == null || title.isBlank() ? "final" : "final-title-" + titleToken(title))
         + "-level-" + (level == null ? GeoAdminLevel.ADMIN3 : level).name().toLowerCase(Locale.ROOT);
      return key(kind, policy, language, latitude, longitude);
   }

   private static String key(
      String kind,
      KnowledgePolicy policy,
      String language,
      double latitude,
      double longitude
   ) {
      return String.format(Locale.ROOT, "%s:%s:%s:%.4f:%.4f", kind, policy.name(), language, latitude, longitude);
   }

   private static String cleanTitle(String value) { return value == null ? "" : value.trim().replaceAll("\\s+", " "); }
   private static String normalizedTitle(String value) {
      return GeoTitleAliases.compact(cleanTitle(value));
   }
   private static String titleToken(String value) { return Integer.toUnsignedString(cleanTitle(value).toLowerCase(Locale.ROOT).hashCode(), 36); }

   public static String currentLanguageCode() { return languageCode(); }

   private static String languageCode() {
      Minecraft minecraft = Minecraft.getInstance();
      if (minecraft != null && minecraft.getLanguageManager() != null) {
         String selected = minecraft.getLanguageManager().getSelected();
         if (selected != null && !selected.isBlank()) return selected;
      }
      return Locale.getDefault().toLanguageTag();
   }
}
