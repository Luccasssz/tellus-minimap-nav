package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.geo.CanonicalPlace;
import com.yucareux.tellusminimap.client.geo.PlaceIdentityStore;
import com.yucareux.tellusminimap.client.geo.PlaceResolver;
import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import com.yucareux.tellusminimap.world.data.source.IndependentReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.AMapReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.BigDataCloudReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.GeoapifyReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.ReverseGeocoder;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;

/**
 * High-precision town/village/marine context resolver used by the full encyclopedia screen.
 *
 * <p>When the minimap already has a nearby successful online place identity, encyclopedia context
 * starts from that same identity. If the shared identity is not precise enough, this service may
 * enrich it with its bounded online resolver chain. No packaged geographic index participates in
 * encyclopedia place identity.</p>
 */
public final class GeoContextService {
   private static final GeoContextService INSTANCE = new GeoContextService();
   private static final int MAX_RESPONSE_BYTES = 512 * 1024;
   private static final int MAX_CACHE = 128;
   private static final long FAILED_CONTEXT_CACHE_MILLIS = 30_000L;
   // Reuse the current online place identity first, then enrich it when the encyclopedia needs more detail.
   // Photon/Nominatim remain zero-configuration precision fallbacks; configured services may enrich them.
   private final IndependentReverseGeocoder reverse = new IndependentReverseGeocoder();
   private final Object cacheLock = new Object();
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final Set<AMapReverseGeocoder> activeAmap = ConcurrentHashMap.newKeySet();
   private final Set<BigDataCloudReverseGeocoder> activeBigDataCloud = ConcurrentHashMap.newKeySet();
   private final Set<GeoapifyReverseGeocoder> activeGeoapify = ConcurrentHashMap.newKeySet();
   private final LinkedHashMap<String, CompletableFuture<GeoContext>> cache = new LinkedHashMap<>(32, 0.75F, true);

   public static GeoContextService get() { return INSTANCE; }
   private GeoContextService() {}

   public CompletableFuture<GeoContext> resolve(double latitude, double longitude) {
      // Interactive consumers follow the shared encyclopedia scope. Callers that require a fixed
      // level should use the explicit overload below.
      return this.resolve(latitude, longitude, ClientAtlasState.adminLevel());
   }

   /**
    * Resolves context with enough precision for the requested encyclopedia scope.
    *
    * <p>The selected level is part of the cache key. Otherwise a previously cached ADMIN3 result
    * could suppress the extra fine reverse lookup required later for TOWN or VILLAGE.</p>
    */
   public CompletableFuture<GeoContext> resolve(double latitude, double longitude, GeoAdminLevel requestedLevel) {
      String lang = languageCode();
      GeoAdminLevel level = requestedLevel == null ? GeoAdminLevel.ADMIN3 : requestedLevel;
      // Reuse the place identity already chosen for the HUD/selected-place panel. This keeps the
      // encyclopedia from starting a visually independent provider race for the same coordinate.
      if (level.ordinal() <= GeoAdminLevel.ADMIN3.ordinal()) {
         PlaceIdentityStore.Match sharedIdentity = PlaceIdentityStore.get().nearest(latitude, longitude, lang, 5.0);
         if (sharedIdentity != null && sharedIdentity.label() != null && sharedIdentity.label().hasAddress()) {
            GeoContext shared = fromAddressLabel(sharedIdentity.label());
            if (hasRequestedLevel(shared, level)) return CompletableFuture.completedFuture(shared);
         }
      }
      String key = lang + ":" + level.name() + ":" + Math.round(latitude * 10000.0) + ":" + Math.round(longitude * 10000.0);
      CompletableFuture<GeoContext> shared;
      synchronized (this.cacheLock) {
         shared = this.cache.get(key);
         if (shared == null) {
            // Gateway and public reverse lookup start independently. A dead configured Gateway
            // therefore cannot prevent Photon/Nominatim from answering within the encyclopedia budget.
            CompletableFuture<GeoContext> gateway = this.resolveGateway(latitude, longitude, lang, level)
               .completeOnTimeout(GeoContext.EMPTY, 1200L, TimeUnit.MILLISECONDS)
               .exceptionally(error -> GeoContext.EMPTY);
            CompletableFuture<GeoContext> onlineReverse = this.resolveReverse(latitude, longitude, locale(lang), level)
               .exceptionally(error -> GeoContext.EMPTY);
            // Paint as soon as one source reaches the requested administrative depth. A slower
            // configured gateway must never hold a ready localized reverse-geocode result off-screen.
            shared = raceContexts(List.of(gateway, onlineReverse), level, 1400L);
            this.cache.put(key, shared);
            while (this.cache.size() > MAX_CACHE) {
               var iterator = this.cache.entrySet().iterator();
               if (!iterator.hasNext()) break;
               iterator.next();
               iterator.remove();
            }
            CompletableFuture<GeoContext> canonical = shared;
            canonical.whenComplete((value, error) -> {
               if (error != null || value == null) {
                  synchronized (this.cacheLock) { this.cache.remove(key, canonical); }
                  return;
               }
               if (!value.water() && value.breadcrumb().isBlank()) {
                  // Keep an empty result briefly. Rendering and rapid selection can otherwise turn
                  // one unavailable provider into an endless retry loop for the same coordinate.
                  DataAsyncScheduler.schedule(() -> {
                     synchronized (this.cacheLock) { this.cache.remove(key, canonical); }
                  }, FAILED_CONTEXT_CACHE_MILLIS, TimeUnit.MILLISECONDS);
               }
            });
         }
      }
      CompletableFuture<GeoContext> detached = new CompletableFuture<>();
      shared.whenComplete((value, error) -> detached.complete(error == null && value != null ? value : GeoContext.EMPTY));
      return detached.thenApply(value -> {
         this.publishCanonicalIdentity(latitude, longitude, lang, value);
         return value;
      });
   }



   private void publishCanonicalIdentity(double latitude, double longitude, String language, GeoContext context) {
      if (context == null || context == GeoContext.EMPTY || context.water() || context.breadcrumb().isBlank()) return;
      AddressLabel label = new AddressLabel(
         context.country(), context.admin1(), context.admin2(), context.admin3(), context.preciseLocality(), context.provider(), false
      );
      CanonicalPlace base = PlaceResolver.resolve(latitude, longitude, language, label);
      List<CanonicalPlace.Alias> aliases = new ArrayList<>();
      String source = context.provider();
      for (String value : List.of(
         context.preciseLocality(), context.admin3(), context.admin2(), context.admin1(), context.country()
      )) {
         if (value != null && !value.isBlank()) aliases.add(new CanonicalPlace.Alias(value, language, source));
      }
      String localName = context.preciseLocality();
      String englishName = normalizeLanguage(language).startsWith("en") ? localName : "";
      CanonicalPlace enriched = PlaceResolver.enrich(
         base, context.countryCode(), context.country(), context.admin1(), context.admin2(), context.admin3(),
         localName, englishName, aliases, 0.88
      );
      if (enriched != null) PlaceIdentityStore.get().put(enriched);
   }

   private static String normalizeLanguage(String value) {
      return value == null ? "" : value.trim().replace('-', '_').toLowerCase(Locale.ROOT);
   }

   public void invalidate(double latitude, double longitude) {
      String suffix = ":" + Math.round(latitude * 10000.0) + ":" + Math.round(longitude * 10000.0);
      synchronized (this.cacheLock) { this.cache.entrySet().removeIf(entry -> entry.getKey().endsWith(suffix)); }
   }

   public void clearSession() {
      List<CompletableFuture<GeoContext>> futures;
      synchronized (this.cacheLock) {
         futures = new ArrayList<>(this.cache.values());
         this.cache.clear();
      }
      this.requests.cancel();
      this.reverse.cancelActiveRequests();
      for (AMapReverseGeocoder amap : List.copyOf(this.activeAmap)) amap.cancelActiveRequests();
      for (BigDataCloudReverseGeocoder bdc : List.copyOf(this.activeBigDataCloud)) bdc.cancelActiveRequests();
      for (GeoapifyReverseGeocoder geoapify : List.copyOf(this.activeGeoapify)) geoapify.cancelActiveRequests();
      this.activeAmap.clear();
      this.activeBigDataCloud.clear();
      this.activeGeoapify.clear();
      for (CompletableFuture<GeoContext> future : futures) if (future != null && !future.isDone()) future.cancel(true);
   }

   private CompletableFuture<GeoContext> resolveGateway(double lat, double lon, String lang, GeoAdminLevel requestedLevel) {
      List<String> gateways = gatewayEndpoints();
      if (gateways.isEmpty()) return CompletableFuture.completedFuture(GeoContext.EMPTY);
      long generation = this.requests.generation();
      List<CompletableFuture<GeoContext>> attempts = new ArrayList<>();
      for (String base : gateways) {
         CompletableFuture<GeoContext> attempt;
         try {
            attempt = CompletableFuture.supplyAsync(() -> {
               if (!this.requests.isCurrent(generation)) return GeoContext.EMPTY;
               try {
                  String url = base + "/geo/context?lat=" + enc(String.format(Locale.ROOT, "%.6f", lat))
                     + "&lon=" + enc(String.format(Locale.ROOT, "%.6f", lon)) + "&lang=" + enc(lang);
                  JsonObject root = this.getJson(url, generation);
                  return new GeoContext(
                     bool(root, "water"), str(root, "continent"), str(root, "country"), str(root, "admin1"), str(root, "admin2"),
                     str(root, "admin3"), str(root, "town"), str(root, "village"), str(root, "neighbourhood"), str(root, "ocean"),
                     str(root, "sea"), firstJson(root, "countryCode", "country_code"), str(root, "provider")
                  );
               } catch (Exception error) {
                  TellusMinimap.LOGGER.debug("Atlas precise context unavailable from {}: {}", base, error.getMessage());
                  return GeoContext.EMPTY;
               }
            }, DataAsyncScheduler.reverseGeocodingExecutor())
               .completeOnTimeout(GeoContext.EMPTY, 1600L, TimeUnit.MILLISECONDS)
               .exceptionally(error -> GeoContext.EMPTY);
         } catch (RejectedExecutionException busy) {
            attempt = CompletableFuture.completedFuture(GeoContext.EMPTY);
         }
         attempts.add(attempt);
      }
      CompletableFuture<?>[] all = attempts.toArray(CompletableFuture[]::new);
      return CompletableFuture.allOf(all).thenApply(ignored -> {
         GeoContext best = GeoContext.EMPTY;
         for (CompletableFuture<GeoContext> attempt : attempts) {
            GeoContext value = attempt.getNow(GeoContext.EMPTY);
            best = betterContext(best, value, requestedLevel);
         }
         return best;
      });
   }

   private CompletableFuture<GeoContext> resolveReverse(double lat, double lon, Locale locale, GeoAdminLevel requestedLevel) {
      List<CompletableFuture<GeoContext>> attempts = new ArrayList<>();
      attempts.add(this.reverse.reverse(lat, lon, locale, reverseTarget(requestedLevel))
         .completeOnTimeout(null, 1600L, TimeUnit.MILLISECONDS)
         .handle((result, error) -> error == null ? fromReverse(result) : GeoContext.EMPTY));

      String bdcKey = ClientConfig.geocodingSourceEnabled("bigdatacloud") ? ClientConfig.configuredBigDataCloudKey() : "";
      if (!bdcKey.isBlank()) {
         BigDataCloudReverseGeocoder provider = new BigDataCloudReverseGeocoder(bdcKey);
         this.activeBigDataCloud.add(provider);
         attempts.add(provider.reverse(lat, lon, locale)
            .completeOnTimeout(null, 1150L, TimeUnit.MILLISECONDS)
            .handle((result, error) -> error == null ? fromReverse(result) : GeoContext.EMPTY)
            .whenComplete((value, error) -> this.activeBigDataCloud.remove(provider)));
      }

      String geoapifyKey = ClientConfig.geocodingSourceEnabled("geoapify") ? ClientConfig.configuredGeoapifyKey() : "";
      if (!geoapifyKey.isBlank()) {
         GeoapifyReverseGeocoder provider = new GeoapifyReverseGeocoder(geoapifyKey);
         this.activeGeoapify.add(provider);
         attempts.add(provider.reverse(lat, lon, locale)
            .completeOnTimeout(null, 1250L, TimeUnit.MILLISECONDS)
            .handle((result, error) -> error == null ? fromReverse(result) : GeoContext.EMPTY)
            .whenComplete((value, error) -> this.activeGeoapify.remove(provider)));
      }

      // AMap is a Chinese-language regional precision source. Keep it out of non-Chinese UI so
      // the configured game language remains the owner of display text.
      String amapKey = ClientConfig.geocodingSourceEnabled("amap") ? ClientConfig.configuredAMapWebKey() : "";
      if (!amapKey.isBlank() && CoordinateAdapters.isInsideChina(lat, lon) && isChineseLocale(locale)) {
         AMapReverseGeocoder provider = new AMapReverseGeocoder(amapKey);
         this.activeAmap.add(provider);
         attempts.add(provider.reverse(lat, lon, locale)
            .completeOnTimeout(null, 1300L, TimeUnit.MILLISECONDS)
            .handle((result, error) -> error == null ? fromReverse(result) : GeoContext.EMPTY)
            .whenComplete((value, error) -> this.activeAmap.remove(provider)));
      }

      return raceContexts(attempts, requestedLevel, 1500L);
   }

   private static CompletableFuture<GeoContext> raceContexts(
      List<CompletableFuture<GeoContext>> attempts, GeoAdminLevel requestedLevel, long firstPaintMs
   ) {
      if (attempts == null || attempts.isEmpty()) return CompletableFuture.completedFuture(GeoContext.EMPTY);
      CompletableFuture<GeoContext> answer = new CompletableFuture<>();
      for (CompletableFuture<GeoContext> attempt : attempts) {
         attempt.thenAccept(value -> {
            GeoContext safe = value == null ? GeoContext.EMPTY : value;
            if (hasRequestedLevel(safe, requestedLevel)) answer.complete(safe);
         });
      }
      CompletableFuture.allOf(attempts.toArray(CompletableFuture[]::new)).thenRun(() ->
         answer.complete(bestCompletedContext(attempts, requestedLevel))
      );
      CompletableFuture.delayedExecutor(Math.max(300L, firstPaintMs), TimeUnit.MILLISECONDS).execute(() ->
         answer.complete(bestCompletedContext(attempts, requestedLevel))
      );
      return answer;
   }

   private static GeoContext bestCompletedContext(List<CompletableFuture<GeoContext>> attempts, GeoAdminLevel level) {
      GeoContext best = GeoContext.EMPTY;
      for (CompletableFuture<GeoContext> attempt : attempts) {
         if (!attempt.isDone() || attempt.isCancelled() || attempt.isCompletedExceptionally()) continue;
         GeoContext value = attempt.getNow(GeoContext.EMPTY);
         best = betterContext(best, value == null ? GeoContext.EMPTY : value, level);
      }
      return best;
   }

   private static boolean needsReverseEnrichment(GeoContext context, GeoAdminLevel level) {
      if (context == null || context.breadcrumb().isBlank()) return true;
      if (context.water()) return false;
      GeoAdminLevel requested = level == null ? GeoAdminLevel.ADMIN3 : level;
      // Only enrich fields required by the selected scope. A valid country/state result must not
      // trigger county-level public reverse-geocoding merely because deeper fields are absent.
      return switch (requested) {
         case COUNTRY -> context.country().isBlank();
         case ADMIN1 -> context.admin1().isBlank();
         case ADMIN2 -> context.admin2().isBlank();
         case ADMIN3 -> context.admin3().isBlank();
         case TOWN -> context.town().isBlank();
         case VILLAGE -> context.village().isBlank();
      };
   }

   private static GeoContext mergeContext(GeoContext primary, GeoContext fallback) {
      if (primary == null || primary.breadcrumb().isBlank()) return fallback == null ? GeoContext.EMPTY : fallback;
      if (fallback == null || fallback.breadcrumb().isBlank()) return primary;
      if (primary.water()) return primary;
      if (!compatibleCountry(primary, fallback)) return primary;
      return new GeoContext(
         false,
         prefer(primary.continent(), fallback.continent()),
         prefer(primary.country(), fallback.country()),
         prefer(primary.admin1(), fallback.admin1()),
         prefer(primary.admin2(), fallback.admin2()),
         prefer(primary.admin3(), fallback.admin3()),
         prefer(primary.town(), fallback.town()),
         prefer(primary.village(), fallback.village()),
         prefer(primary.neighbourhood(), fallback.neighbourhood()),
         prefer(primary.ocean(), fallback.ocean()),
         prefer(primary.sea(), fallback.sea()),
         prefer(primary.countryCode(), fallback.countryCode()),
         primary.provider().isBlank() ? fallback.provider() : primary.provider() + "+" + fallback.provider()
      );
   }

   private static GeoContext mergeBestContext(GeoContext preferred, GeoContext alternative, GeoAdminLevel level) {
      GeoContext left = preferred == null ? GeoContext.EMPTY : preferred;
      GeoContext right = alternative == null ? GeoContext.EMPTY : alternative;
      if (left.breadcrumb().isBlank() && !left.water()) return right;
      if (right.breadcrumb().isBlank() && !right.water()) return left;
      GeoContext primary = betterContext(left, right, level);
      GeoContext secondary = primary == left ? right : left;
      return mergeContext(primary, secondary);
   }

   private static GeoContext betterContext(GeoContext left, GeoContext right, GeoAdminLevel level) {
      return contextScore(right, level) > contextScore(left, level) ? right : left;
   }

   private static int contextScore(GeoContext context, GeoAdminLevel level) {
      if (context == null) return -1;
      if (context.water()) return 200;
      int score = hasRequestedLevel(context, level) ? 100 : 0;
      if (!context.country().isBlank()) score += 1;
      if (!context.admin1().isBlank()) score += 2;
      if (!context.admin2().isBlank()) score += 3;
      if (!context.admin3().isBlank()) score += 4;
      if (!context.town().isBlank()) score += 5;
      if (!context.village().isBlank()) score += 6;
      return score;
   }

   private static boolean hasRequestedLevel(GeoContext context, GeoAdminLevel level) {
      if (context == null) return false;
      if (context.water()) return true;
      GeoAdminLevel requested = level == null ? GeoAdminLevel.ADMIN3 : level;
      return !context.titleFor(requested).isBlank();
   }

   private static boolean compatibleCountry(GeoContext left, GeoContext right) {
      String leftCode = normalizedCountryCode(left == null ? "" : left.countryCode());
      String rightCode = normalizedCountryCode(right == null ? "" : right.countryCode());
      if (!leftCode.isBlank() && !rightCode.isBlank()) return leftCode.equals(rightCode);
      String leftName = normalizedCountryName(left == null ? "" : left.country());
      String rightName = normalizedCountryName(right == null ? "" : right.country());
      return leftName.isBlank() || rightName.isBlank() || leftName.equals(rightName);
   }

   private static String normalizedCountryCode(String value) {
      String code = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
      return code.equals("mac") ? "mo" : code;
   }

   private static String normalizedCountryName(String value) {
      return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s._-]+", "");
   }

   private static IndependentReverseGeocoder.Target reverseTarget(GeoAdminLevel level) {
      return switch (level == null ? GeoAdminLevel.ADMIN3 : level) {
         case COUNTRY -> IndependentReverseGeocoder.Target.COUNTRY;
         case ADMIN1 -> IndependentReverseGeocoder.Target.ADMIN1;
         case ADMIN2 -> IndependentReverseGeocoder.Target.ADMIN2;
         case ADMIN3 -> IndependentReverseGeocoder.Target.ADMIN3;
         case TOWN -> IndependentReverseGeocoder.Target.TOWN;
         case VILLAGE -> IndependentReverseGeocoder.Target.VILLAGE;
      };
   }

   private static boolean isChineseLocale(Locale locale) {
      return locale != null && locale.getLanguage().toLowerCase(Locale.ROOT).startsWith("zh");
   }

   private static String prefer(String primary, String fallback) {
      return primary == null || primary.isBlank() ? (fallback == null ? "" : fallback) : primary;
   }


   private static GeoContext fromAddressLabel(AddressLabel label) {
      if (label == null || !label.hasAddress()) return GeoContext.EMPTY;
      return new GeoContext(false, "", label.country(), label.level1(), label.level2(), label.level3(), "", "", "", "", "", "", label.provider());
   }

   private static GeoContext fromReverse(ReverseGeocoder.Result result) {
      if (result == null) return GeoContext.EMPTY;
      Map<String, String> a = result.address();
      String countryCode = result.countryCode() == null ? "" : result.countryCode().trim().toLowerCase(Locale.ROOT);
      String country = first(a, "country");
      String admin1 = first(a, "admin1", "state", "province", "region");
      String admin2 = first(a, "admin2", "state_district", "prefecture", "county", "city", "municipality");
      String admin3 = first(a, "admin3", "district", "city_district", "borough");

      if ("cn".equals(countryCode)) {
         if (admin2.isBlank()) admin2 = first(a, "city", "prefecture", "state_district", "municipality");
         if (admin3.isBlank()) admin3 = first(a, "county", "district", "city_district", "borough");
         if (country.isBlank() || country.equalsIgnoreCase("china") || country.contains("中华") || country.contains("中國")) country = "中国";
      } else if ("tw".equals(countryCode)) {
         country = "台湾";
         if (admin2.isBlank()) admin2 = first(a, "city", "county", "municipality", "state_district");
         if (admin3.isBlank()) admin3 = first(a, "district", "city_district", "borough");
         if (sameTop(admin1, "台湾") || isChinaTop(admin1)) admin1 = "";
      } else if ("hk".equals(countryCode)) {
         country = "香港";
         if (sameTop(admin1, "香港") || isChinaTop(admin1)) admin1 = "";
         if (admin3.isBlank()) admin3 = first(a, "district", "city_district", "borough");
      } else if ("mo".equals(countryCode) || "mac".equals(countryCode)) {
         country = "澳门";
         if (sameTop(admin1, "澳门") || isChinaTop(admin1)) admin1 = "";
         if (admin3.isBlank()) admin3 = first(a, "district", "city_district", "borough");
      } else if ("us".equals(countryCode)) {
         if (admin2.isBlank()) admin2 = first(a, "county", "state_district");
         if (admin3.isBlank()) admin3 = first(a, "city", "municipality", "city_district", "borough", "district");
      }

      String town = first(a, "town", "township", "municipality");
      if (("cn".equals(countryCode) || "tw".equals(countryCode) || "hk".equals(countryCode) || "mo".equals(countryCode) || "mac".equals(countryCode))
         && town.isBlank()) town = first(a, "localadmin");
      String village = first(a, "village", "hamlet");
      String neighbourhood = first(a, "neighbourhood", "neighborhood", "suburb", "quarter");
      String ocean = first(a, "ocean");
      String sea = first(a, "sea", "water", "bay", "strait");
      boolean water = !ocean.isBlank() || !sea.isBlank();
      return new GeoContext(water, first(a, "continent"), country, admin1, admin2, admin3, town, village,
         neighbourhood, ocean, sea, countryCode, result.provider());
   }

   private static boolean isChinaTop(String value) {
      String text = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
      return text.equals("中国") || text.equals("中國") || text.equals("中华人民共和国")
         || text.equals("中華人民共和國") || text.equals("china") || text.equals("people's republic of china")
         || text.equals("peoples republic of china") || text.equals("prc");
   }

   private static boolean sameTop(String value, String top) {
      if (value == null || value.isBlank()) return false;
      String text = AddressLabel.normalizePoliticalDisplayText(value.trim());
      if ("台湾".equals(top)) {
         String lower = text.toLowerCase(Locale.ROOT);
         return text.contains("台湾") || text.contains("臺灣")
            || lower.equals("taiwan") || lower.contains("republic of china") || lower.equals("roc") || lower.contains("taiwan, province of china");
      }
      if ("香港".equals(top)) return text.contains("香港") || text.equalsIgnoreCase("hong kong") || text.toLowerCase(Locale.ROOT).contains("hong kong sar");
      if ("澳门".equals(top)) return text.contains("澳门") || text.contains("澳門") || text.equalsIgnoreCase("macao") || text.equalsIgnoreCase("macau");
      return false;
   }

   private static List<String> gatewayEndpoints() {
      LinkedHashSet<String> endpoints = new LinkedHashSet<>();
      if (!ClientConfig.geocodingSourceEnabled("atlas")) return List.of();
      String regional = trimSlash(ClientConfig.configuredAtlasRegionalEndpoint());
      String global = trimSlash(ClientConfig.configuredAtlasGlobalEndpoint());
      if (!regional.isBlank()) endpoints.add(regional);
      if (!global.isBlank()) endpoints.add(global);
      return List.copyOf(endpoints);
   }

   private JsonObject getJson(String url, long generation) throws IOException {
      URI uri = URI.create(url);
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, generation, 3000, 6500, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; precise geo context)", AtlasGatewayAuth.headers(uri, Map.of("Accept", "application/json"))
      );
      if (response.status() == 404) return new JsonObject();
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      JsonElement parsed = JsonParser.parseString(response.utf8());
      if (!parsed.isJsonObject()) throw new IOException("invalid geo context JSON");
      return parsed.getAsJsonObject();
   }

   private static String first(Map<String, String> values, String... keys) {
      for (String key : keys) { String value = values.getOrDefault(key, "").trim(); if (!value.isBlank()) return value; }
      return "";
   }
   private static String str(JsonObject o, String k) { try { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString().trim() : ""; } catch (RuntimeException ignored) { return ""; } }
   private static String firstJson(JsonObject o, String... keys) { for (String key : keys) { String value = str(o, key); if (!value.isBlank()) return value; } return ""; }
   private static boolean bool(JsonObject o, String k) { try { return o.has(k) && o.get(k).getAsBoolean(); } catch (RuntimeException ignored) { return false; } }
   private static String languageCode() {
      try { String v = Minecraft.getInstance().getLanguageManager().getSelected(); if (v != null && !v.isBlank()) return v.toLowerCase(Locale.ROOT); }
      catch (RuntimeException ignored) {}
      return Locale.getDefault().toLanguageTag().replace('-', '_').toLowerCase(Locale.ROOT);
   }
   private static Locale locale(String code) { Locale l = Locale.forLanguageTag(code.replace('_', '-')); return l.getLanguage().isBlank() ? Locale.getDefault() : l; }
   private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
   private static String trimSlash(String value) { String v = value == null ? "" : value.trim(); while (v.endsWith("/")) v = v.substring(0, v.length() - 1); return v; }
}
