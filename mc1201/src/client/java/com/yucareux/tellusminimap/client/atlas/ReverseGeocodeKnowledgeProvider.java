package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.geo.AddressNormalizer;
import com.yucareux.tellusminimap.world.data.source.IndependentReverseGeocoder;
import com.yucareux.tellusminimap.world.data.source.ReverseGeocoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Online reverse-geocoded geographic information provider.
 * It never uses Tellus packaged/offline place data and never invents a photograph.
 */
public final class ReverseGeocodeKnowledgeProvider implements GeoKnowledgeProvider {
   private final ReverseGeocoder geocoder;
   private final AddressNormalizer normalizer = new AddressNormalizer();

   public ReverseGeocodeKnowledgeProvider() {
      this(new IndependentReverseGeocoder());
   }

   private ReverseGeocodeKnowledgeProvider(ReverseGeocoder geocoder) {
      this.geocoder = geocoder;
   }

   /**
    * Separate place-name resolver for encyclopedia title discovery. It never uses the minimap's
    * HUD place lane and therefore cannot be blocked by, cancel, or rate-limit HUD place labels.
    * Photon gets a short chance to provide county/district precision, followed by online Nominatim.
    */
   static ReverseGeocodeKnowledgeProvider onlineIndependent() {
      return new ReverseGeocodeKnowledgeProvider(new IndependentReverseGeocoder());
   }

   @Override
   public CompletableFuture<Optional<GeoArticle>> findNearest(double latitude, double longitude, String language) {
      if (!validCoordinate(latitude, longitude)) return CompletableFuture.completedFuture(Optional.<GeoArticle>empty());
      Locale locale = locale(language);
      return this.geocoder.reverse(latitude, longitude, locale).thenApply(result -> {
         if (result == null) return Optional.<GeoArticle>empty();
         AddressLabel label = this.normalizer.normalize(result, latitude, longitude);
         if (label == null || !label.hasAddress()) return Optional.<GeoArticle>empty();

         String title = label.lowestStableLevel();
         if (title == null || title.isBlank()) title = label.breadcrumb();
         if (title == null || title.isBlank()) return Optional.<GeoArticle>empty();

         List<GeoArticle.GeoFact> facts = new ArrayList<>();
         addFact(facts, localized(language, "国家/地区", "Country / region"), label.country());
         addFact(facts, localized(language, "一级行政区", "Region"), label.level1());
         addFact(facts, localized(language, "城市/地区", "City / area"), label.level2());
         addFact(facts, localized(language, "区县/地方", "District / locality"), label.level3());

         String hierarchy = label.breadcrumb();
         String summary = localized(language,
            "该位置位于" + hierarchy + "。这是在线逆地理编码返回的基础地理信息。",
            "This location is in " + hierarchy + ". This is basic geographic information returned by online reverse geocoding."
         );
         return Optional.of(new GeoArticle(
            "reverse:" + result.provider() + ":" + round(latitude) + ":" + round(longitude),
            title,
            hierarchy,
            summary,
            latitude,
            longitude,
            0.0,
            "",
            "",
            "",
            "",
            result.provider(),
            "",
            facts
         ));
      }).exceptionally(error -> Optional.<GeoArticle>empty());
   }

   @Override
   public void cancelActiveRequests() {
      this.geocoder.cancelActiveRequests();
   }

   private static void addFact(List<GeoArticle.GeoFact> facts, String label, String value) {
      if (value != null && !value.isBlank()) facts.add(new GeoArticle.GeoFact(label, value));
   }

   private static String localized(String language, String zh, String en) {
      if (language == null) return en;
      String normalized = language.toLowerCase(Locale.ROOT).replace('-', '_');
      return normalized.startsWith("zh") ? zh : en;
   }

   private static Locale locale(String language) {
      if (language == null || language.isBlank()) return Locale.getDefault();
      Locale parsed = Locale.forLanguageTag(language.replace('_', '-'));
      return parsed.getLanguage().isBlank() ? Locale.getDefault() : parsed;
   }

   private static String round(double value) {
      return String.format(Locale.ROOT, "%.4f", value);
   }

   private static boolean validCoordinate(double lat, double lon) {
      return Double.isFinite(lat) && Double.isFinite(lon)
         && lat >= -85.05112878 && lat <= 85.05112878
         && lon >= -180.0 && lon <= 180.0;
   }
}
