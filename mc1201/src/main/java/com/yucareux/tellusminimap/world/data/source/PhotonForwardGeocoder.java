package com.yucareux.tellusminimap.world.data.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Zero-key Photon forward geocoder used by TM52.2 as the global search fallback before Nominatim.
 *
 * <p>Unlike {@link NominatimGeocoder}, Photon may also be used for deliberately throttled
 * autocomplete. The caller owns debounce/rate policy; this implementation performs one bounded HTTP
 * request and returns contextual geographic candidates.</p>
 */
public final class PhotonForwardGeocoder implements Geocoder {
   private static final int CONNECT_TIMEOUT_MS = 3000;
   private static final int READ_TIMEOUT_MS = 6500;
   private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
   private static final int MAX_RESULTS = 10;
   private static final String API = "https://photon.komoot.io/api/";

   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();

   @Override
   public double[] get(String place) {
      // Free-text search stays candidate-based. The player must choose a result.
      return null;
   }

   public Suggestion[] searchSubmitted(String place, int requestedLimit, String language) throws IOException {
      return this.search(place, requestedLimit, language);
   }

   public Suggestion[] suggest(String place, String language) throws IOException {
      String query = clean(place);
      if (query.length() < 3) return new Suggestion[0];
      return this.search(query, 5, language);
   }

   @Override
   public Suggestion[] suggest(String place) throws IOException {
      return this.suggest(place, Locale.getDefault().getLanguage());
   }

   private Suggestion[] search(String place, int requestedLimit, String language) throws IOException {
      String query = clean(place);
      if (query.isBlank()) return new Suggestion[0];
      int limit = Math.max(1, Math.min(MAX_RESULTS, requestedLimit));
      String lang = clean(language).replace('_', '-');
      if (lang.isBlank()) lang = "en";
      int dash = lang.indexOf('-');
      if (dash > 0) lang = lang.substring(0, dash);

      long token = this.requests.generation();
      URI uri = URI.create(API + "?q=" + enc(query) + "&limit=" + limit + "&lang=" + enc(lang));
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; Photon place search)",
         Map.of("Accept", "application/geo+json, application/json", "Accept-Language", lang)
      );
      if (response.status() == 429) {
         throw new GeocoderException(GeocoderException.Reason.RATE_LIMITED, 429, "Photon rate limited the request");
      }
      if (response.status() >= 500) {
         throw new GeocoderException(GeocoderException.Reason.SERVER_ERROR, response.status(), "Photon server error");
      }
      if (response.status() != 200) {
         throw new GeocoderException(GeocoderException.Reason.HTTP_ERROR, response.status(), "Photon returned HTTP " + response.status());
      }

      JsonElement parsed = JsonParser.parseString(response.utf8());
      if (!parsed.isJsonObject()) return new Suggestion[0];
      JsonArray features = array(parsed.getAsJsonObject(), "features");
      if (features == null) return new Suggestion[0];

      List<Suggestion> out = new ArrayList<>();
      LinkedHashSet<String> seen = new LinkedHashSet<>();
      for (JsonElement element : features) {
         if (!element.isJsonObject()) continue;
         Suggestion suggestion = parseFeature(element.getAsJsonObject());
         if (suggestion == null) continue;
         String key = Math.round(suggestion.latitude() * 100000.0) + ":" + Math.round(suggestion.longitude() * 100000.0)
            + ":" + suggestion.displayName().toLowerCase(Locale.ROOT);
         if (seen.add(key)) out.add(suggestion);
         if (out.size() >= limit) break;
      }
      return out.toArray(Suggestion[]::new);
   }

   static Suggestion parseFeature(JsonObject feature) {
      JsonObject properties = object(feature, "properties");
      JsonObject geometry = object(feature, "geometry");
      JsonArray coordinates = geometry == null ? null : array(geometry, "coordinates");
      if (properties == null || coordinates == null || coordinates.size() < 2) return null;
      double longitude = number(coordinates.get(0), Double.NaN);
      double latitude = number(coordinates.get(1), Double.NaN);
      if (!valid(latitude, longitude)) return null;

      String osmValue = str(properties, "osm_value").toLowerCase(Locale.ROOT);
      String type = str(properties, "type").toLowerCase(Locale.ROOT);
      if (!geographicType(osmValue, type)) return null;

      String name = firstNonBlank(
         str(properties, "name"), str(properties, "city"), str(properties, "town"),
         str(properties, "village"), str(properties, "district"), str(properties, "county"),
         str(properties, "state"), str(properties, "country")
      );
      if (name.isBlank()) return null;

      LinkedHashSet<String> context = new LinkedHashSet<>();
      for (String value : List.of(
         str(properties, "district"), str(properties, "city"), str(properties, "town"),
         str(properties, "county"), str(properties, "state"), str(properties, "country")
      )) {
         if (!value.isBlank() && !value.equalsIgnoreCase(name)) context.add(value);
      }
      return new Suggestion(name, String.join(" · ", context), latitude, longitude);
   }

   private static boolean geographicType(String osmValue, String type) {
      String value = firstNonBlank(osmValue, type).toLowerCase(Locale.ROOT);
      if (value.isBlank()) return true;
      return value.equals("administrative") || value.equals("country") || value.equals("state")
         || value.equals("region") || value.equals("county") || value.equals("municipality")
         || value.equals("city") || value.equals("town") || value.equals("village")
         || value.equals("hamlet") || value.equals("suburb") || value.equals("quarter")
         || value.equals("neighbourhood") || value.equals("neighborhood") || value.equals("locality")
         || value.equals("island") || value.equals("islet") || value.equals("place");
   }

   @Override
   public void cancelActiveRequests() { this.requests.cancel(); }

   private static JsonObject object(JsonObject root, String key) {
      JsonElement value = root == null ? null : root.get(key);
      return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
   }

   private static JsonArray array(JsonObject root, String key) {
      JsonElement value = root == null ? null : root.get(key);
      return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
   }

   private static String str(JsonObject root, String key) {
      try {
         JsonElement value = root == null ? null : root.get(key);
         return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : "";
      } catch (RuntimeException ignored) { return ""; }
   }

   private static double number(JsonElement value, double fallback) {
      try { return value != null && value.isJsonPrimitive() ? value.getAsDouble() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }

   private static boolean valid(double latitude, double longitude) {
      return Double.isFinite(latitude) && Double.isFinite(longitude)
         && latitude >= -85.05112878 && latitude <= 85.05112878
         && longitude >= -180.0 && longitude <= 180.0;
   }

   private static String firstNonBlank(String... values) {
      if (values != null) for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }

   private static String clean(String value) { return value == null ? "" : value.trim(); }
   private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
