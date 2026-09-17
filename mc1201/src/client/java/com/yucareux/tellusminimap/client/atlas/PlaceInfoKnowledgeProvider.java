package com.yucareux.tellusminimap.client.atlas;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Explicit online place-information fallback used only after verified encyclopedia providers fail.
 *
 * <p>This provider deliberately does <strong>not</strong> claim to return an encyclopedia article.
 * Every result has a {@code place-info:} id, allowing the UI to label it as geographic context and
 * avoid expansion/video requests. It intentionally has no packaged/offline place-name fallback:
 * when online context is unavailable, the details UI reports that quietly instead of shipping stale
 * geographic names.</p>
 */
final class PlaceInfoKnowledgeProvider {

   CompletableFuture<Optional<GeoArticle>> findNearest(
      double latitude, double longitude, String language, GeoAdminLevel requestedLevel
   ) {
      if (!validCoordinate(latitude, longitude)) return CompletableFuture.completedFuture(Optional.empty());
      GeoAdminLevel level = requestedLevel == null ? GeoAdminLevel.ADMIN3 : requestedLevel;
      return GeoContextService.get().resolve(latitude, longitude, level)
         .completeOnTimeout(GeoContext.EMPTY, 2600L, TimeUnit.MILLISECONDS)
         .exceptionally(error -> GeoContext.EMPTY)
         .thenApply(value -> fromContext(value, latitude, longitude, language, level));
   }

   private static Optional<GeoArticle> fromContext(
      GeoContext context, double latitude, double longitude, String language, GeoAdminLevel requestedLevel
   ) {
      if (!useful(context)) return Optional.empty();
      GeoAdminLevel effective = context.water() ? GeoAdminLevel.COUNTRY : context.nearestAvailable(requestedLevel);
      String title = context.water() ? context.preciseLocality() : context.titleFor(effective);
      if (title.isBlank()) title = context.preciseLocality();
      if (title.isBlank()) title = context.breadcrumb();
      if (title.isBlank()) return Optional.empty();

      List<GeoArticle.GeoFact> facts = new ArrayList<>();
      if (context.water()) {
         addFact(facts, localized(language, "海域", "Sea"), context.sea());
         addFact(facts, localized(language, "大洋", "Ocean"), context.ocean());
      } else {
         addFact(facts, localized(language, "国家/地区", "Country / region"), context.country());
         addFact(facts, localized(language, "一级行政区", "Region"), context.admin1());
         addFact(facts, localized(language, "城市/地区", "City / area"), context.admin2());
         addFact(facts, localized(language, "区县/地方", "District / locality"), context.admin3());
         addFact(facts, localized(language, "乡镇", "Town"), context.town());
         addFact(facts, localized(language, "村庄", "Village"), context.village());
      }
      return Optional.of(placeInfo(
         title, context.breadcrumb(), latitude, longitude, language, context.provider(), facts
      ));
   }

   private static GeoArticle placeInfo(
      String title, String hierarchy, double latitude, double longitude,
      String language, String provider, List<GeoArticle.GeoFact> facts
   ) {
      String description = localized(language, "基本信息", "Basic information");
      String summary = "";
      String source = provider == null || provider.isBlank() ? "Tellus online place information" : provider;
      return new GeoArticle(
         "place-info:context:" + round(latitude) + ":" + round(longitude),
         title, description, summary, latitude, longitude, 0.0,
         "", "", "", "", source, "", facts
      );
   }

   private static boolean useful(GeoContext context) {
      return context != null && context != GeoContext.EMPTY
         && (context.water() ? !context.preciseLocality().isBlank() : !context.breadcrumb().isBlank());
   }
   private static void addFact(List<GeoArticle.GeoFact> facts, String label, String value) {
      if (value != null && !value.isBlank()) facts.add(new GeoArticle.GeoFact(label, value));
   }
   private static String localized(String language, String zh, String en) {
      String normalized = language == null ? "" : language.toLowerCase(Locale.ROOT).replace('-', '_');
      return normalized.startsWith("zh") ? zh : en;
   }
   private static String round(double value) { return String.format(Locale.ROOT, "%.4f", value); }
   private static boolean validCoordinate(double lat, double lon) {
      return Double.isFinite(lat) && Double.isFinite(lon)
         && lat >= -85.05112878 && lat <= 85.05112878 && lon >= -180.0 && lon <= 180.0;
   }

   void cancelActiveRequests() {
      // GeoContextService owns its bounded online request lifecycle; there is no offline lane here.
   }
}
