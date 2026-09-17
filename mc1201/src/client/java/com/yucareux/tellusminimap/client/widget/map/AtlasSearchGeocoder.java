package com.yucareux.tellusminimap.client.widget.map;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.atlas.AtlasGatewayAuth;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import com.yucareux.tellusminimap.world.data.source.Geocoder;
import com.yucareux.tellusminimap.world.data.source.GeocoderException;
import com.yucareux.tellusminimap.world.data.source.NominatimGeocoder;
import com.yucareux.tellusminimap.world.data.source.PhotonForwardGeocoder;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;

/**
 * Smart place search front-end.
 *
 * <p>Autocomplete never abuses the public Nominatim endpoint. Suggestions use an optional Atlas
 * search gateway and, when configured, AMap Input Tips. Pressing Enter performs a one-shot
 * online candidate search (including Nominatim fallback) and still requires the player to choose a result.
 * Gateway result labels include continent/country/admin context.</p>
 */
public final class AtlasSearchGeocoder implements Geocoder {
   private static final int MAX_RESULTS = 6;
   private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
   private final PhotonForwardGeocoder photon = new PhotonForwardGeocoder();
   private final NominatimGeocoder explicitFallback = new NominatimGeocoder();
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();

   /**
    * Free-text search is intentionally not reduced to one coordinate. The submitted-search path
    * below returns contextual candidates and the controller waits for an explicit player choice.
    */
   @Override
   public double[] get(String place) {
      return null;
   }

   /** One-shot search for an explicitly submitted query. No candidate is accepted here. */
   public Geocoder.Suggestion[] searchSubmitted(String place) throws IOException {
      String query = clean(place);
      if (query.isBlank()) return new Geocoder.Suggestion[0];
      long token = this.requests.generation();
      LinkedHashSet<ResultKey> seen = new LinkedHashSet<>();
      ArrayList<Geocoder.Suggestion> results = new ArrayList<>();
      IOException lastFailure = null;
      boolean successfulResponse = false;

      // Configured Atlas is the primary submitted-search source. It carries the richest structured
      // administrative context and must not be starved by a full Nominatim result page.
      for (String endpoint : ClientConfig.configuredSearchEndpoints()) {
         if (results.size() >= MAX_RESULTS) break;
         try {
            JsonObject root = this.getJson(trimSlash(endpoint) + "/search/find?q=" + enc(query) + "&lang=" + enc(languageCode()) + "&limit=" + MAX_RESULTS, token);
            appendResults(root, results, seen);
            successfulResponse = true;
         } catch (GeocoderException cancelled) {
            if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
            lastFailure = cancelled;
         } catch (IOException error) {
            lastFailure = error;
            TellusMinimap.LOGGER.debug("Atlas submitted search unavailable from {}: {}", endpoint, error.getMessage());
         }
      }
      if (!results.isEmpty()) return resultArray(results);

      if (results.isEmpty()) {
         String amapKey = ClientConfig.configuredAMapWebKey();
         if (!amapKey.isBlank()) {
            try {
               for (Geocoder.Suggestion suggestion : this.amapTips(query, amapKey, token)) {
                  add(results, seen, suggestion);
                  if (results.size() >= MAX_RESULTS) break;
               }
               successfulResponse = true;
            } catch (GeocoderException cancelled) {
               if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
               lastFailure = cancelled;
            } catch (IOException error) {
               lastFailure = error;
               TellusMinimap.LOGGER.debug("AMap submitted search unavailable: {}", error.getMessage());
            }
         }
      }
      if (!results.isEmpty()) return resultArray(results);

      if (results.isEmpty()) {
         String geoapifyKey = ClientConfig.configuredGeoapifyKey();
         if (!geoapifyKey.isBlank()) {
            try {
               for (Geocoder.Suggestion suggestion : this.geoapifySearch(query, geoapifyKey, false, token)) {
                  add(results, seen, suggestion);
                  if (results.size() >= MAX_RESULTS) break;
               }
               successfulResponse = true;
            } catch (GeocoderException cancelled) {
               if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
               lastFailure = cancelled;
            } catch (IOException error) {
               lastFailure = error;
               TellusMinimap.LOGGER.debug("Geoapify submitted search unavailable: {}", error.getMessage());
            }
         }
      }
      if (!results.isEmpty()) return resultArray(results);

      // Photon is the zero-config global forward-search tier. It runs before public Nominatim so
      // an ordinary installation has a resilient global search without an API key.
      if (results.isEmpty()) {
         try {
            for (Geocoder.Suggestion suggestion : this.photon.searchSubmitted(query, MAX_RESULTS - results.size(), languageCode())) {
               add(results, seen, suggestion);
               if (results.size() >= MAX_RESULTS) break;
            }
            successfulResponse = true;
         } catch (GeocoderException cancelled) {
            if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
            lastFailure = cancelled;
         } catch (IOException error) {
            lastFailure = error;
            TellusMinimap.LOGGER.debug("Photon submitted search unavailable: {}", error.getMessage());
         }
      }
      if (!results.isEmpty()) return resultArray(results);

      // Public Nominatim is the final low-frequency fallback and is never used for autocomplete.
      if (results.isEmpty()) {
         try {
            for (Geocoder.Suggestion suggestion : this.explicitFallback.searchSubmitted(query, MAX_RESULTS - results.size())) {
               add(results, seen, suggestion);
               if (results.size() >= MAX_RESULTS) break;
            }
            successfulResponse = true;
         } catch (GeocoderException cancelled) {
            if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
            lastFailure = cancelled;
         } catch (IOException error) {
            lastFailure = error;
            TellusMinimap.LOGGER.debug("Nominatim submitted search unavailable: {}", error.getMessage());
         }
      }

      if (results.isEmpty() && !successfulResponse && lastFailure != null) throw lastFailure;
      return results.stream().limit(MAX_RESULTS).toArray(Geocoder.Suggestion[]::new);
   }

   /** Local suggestions are only player-selected recent searches; no gazetteer ships with Tellus. */
   public Geocoder.Suggestion[] suggestLocal(String place) {
      return SearchHistoryStore.INSTANCE.suggest(place, MAX_RESULTS);
   }

   /** True when typing can produce remote suggestions without using the public Nominatim API. */
   public boolean hasRemoteAutocompleteProvider() {
      // Photon provides a throttled, zero-key global suggestion lane. Public Nominatim remains
      // excluded because its public usage policy does not allow client-side autocomplete.
      return true;
   }

   public static void clearSearchHistory() { SearchHistoryStore.INSTANCE.clear(); }

   public static int searchHistoryEntries() { return SearchHistoryStore.INSTANCE.size(); }

   /** Network-only autocomplete results; callers can merge these with suggestLocal progressively. */
   public Geocoder.Suggestion[] suggestRemote(String place) throws IOException {
      String query = clean(place);
      if (query.length() < 1) return new Geocoder.Suggestion[0];
      long token = this.requests.generation();
      LinkedHashSet<ResultKey> seen = new LinkedHashSet<>();
      ArrayList<Geocoder.Suggestion> results = new ArrayList<>();
      IOException lastFailure = null;
      boolean attempted = false;
      boolean successfulResponse = false;

      for (String endpoint : ClientConfig.configuredSearchEndpoints()) {
         attempted = true;
         if (results.size() >= MAX_RESULTS) break;
         try {
            JsonObject root = this.getJson(trimSlash(endpoint) + "/search/suggest?q=" + enc(query) + "&lang=" + enc(languageCode()) + "&limit=" + MAX_RESULTS, token);
            appendResults(root, results, seen);
            successfulResponse = true;
         } catch (GeocoderException cancelled) {
            if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
            lastFailure = cancelled;
         } catch (IOException error) {
            lastFailure = error;
            TellusMinimap.LOGGER.debug("Atlas autocomplete unavailable from {}: {}", endpoint, error.getMessage());
         }
      }
      if (!results.isEmpty()) return resultArray(results);

      if (results.isEmpty()) {
         String amapKey = ClientConfig.configuredAMapWebKey();
         if (!amapKey.isBlank()) {
            attempted = true;
            try {
               for (Geocoder.Suggestion suggestion : this.amapTips(query, amapKey, token)) {
                  add(results, seen, suggestion);
                  if (results.size() >= MAX_RESULTS) break;
               }
               successfulResponse = true;
            } catch (GeocoderException cancelled) {
               if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
               lastFailure = cancelled;
            } catch (IOException error) {
               lastFailure = error;
               TellusMinimap.LOGGER.debug("AMap autocomplete unavailable: {}", error.getMessage());
            }
         }
      }
      if (!results.isEmpty()) return resultArray(results);
      if (results.isEmpty()) {
         String geoapifyKey = ClientConfig.configuredGeoapifyKey();
         if (!geoapifyKey.isBlank()) {
            attempted = true;
            try {
               for (Geocoder.Suggestion suggestion : this.geoapifySearch(query, geoapifyKey, true, token)) {
                  add(results, seen, suggestion);
                  if (results.size() >= MAX_RESULTS) break;
               }
               successfulResponse = true;
            } catch (GeocoderException cancelled) {
               if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
               lastFailure = cancelled;
            } catch (IOException error) {
               lastFailure = error;
               TellusMinimap.LOGGER.debug("Geoapify autocomplete unavailable: {}", error.getMessage());
            }
         }
      }
      if (!results.isEmpty()) return resultArray(results);

      // Zero-config Photon suggestions are deliberately delayed by PlaceSearchController and only
      // start after two characters, keeping one-character edits out of the network path while
      // allowing common two-character Chinese place names to receive suggestions.
      if (results.isEmpty() && query.length() >= 2) {
         attempted = true;
         try {
            for (Geocoder.Suggestion suggestion : this.photon.suggest(query, languageCode())) {
               add(results, seen, suggestion);
               if (results.size() >= MAX_RESULTS) break;
            }
            successfulResponse = true;
         } catch (GeocoderException cancelled) {
            if (cancelled.reason() == GeocoderException.Reason.CANCELLED) throw cancelled;
            lastFailure = cancelled;
         } catch (IOException error) {
            lastFailure = error;
            TellusMinimap.LOGGER.debug("Photon autocomplete unavailable: {}", error.getMessage());
         }
      }

      if (results.isEmpty() && attempted && !successfulResponse && lastFailure != null) throw lastFailure;
      return results.stream().limit(MAX_RESULTS).toArray(Geocoder.Suggestion[]::new);
   }

   @Override
   public Geocoder.Suggestion[] suggest(String place) throws IOException {
      return this.suggestRemote(place);
   }


   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
      this.photon.cancelActiveRequests();
      this.explicitFallback.cancelActiveRequests();
   }


   private List<Geocoder.Suggestion> geoapifySearch(String query, String key, boolean autocomplete, long token) throws IOException {
      String endpoint = autocomplete ? "autocomplete" : "search";
      String url = "https://api.geoapify.com/v1/geocode/" + endpoint
         + "?text=" + enc(query) + "&format=json&limit=" + MAX_RESULTS
         + "&lang=" + enc(languageCode()) + "&apiKey=" + enc(key);
      JsonObject root = this.getJson(url, token);
      ArrayList<Geocoder.Suggestion> out = new ArrayList<>();
      for (JsonElement element : array(root, "results")) {
         if (!element.isJsonObject()) continue;
         JsonObject result = element.getAsJsonObject();
         double latitude = number(result, "lat", Double.NaN);
         double longitude = number(result, "lon", Double.NaN);
         if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) continue;
         String name = firstNonBlank(
            str(result, "name"), str(result, "city"), str(result, "county"), str(result, "state"),
            firstDisplayPart(str(result, "formatted"))
         );
         if (name.isBlank()) continue;
         String context = joinContext(
            str(result, "city"), str(result, "county"), str(result, "state"), str(result, "country")
         );
         out.add(new Geocoder.Suggestion(name, context, latitude, longitude));
         if (out.size() >= MAX_RESULTS) break;
      }
      return out;
   }

   private Geocoder.Suggestion amapTextSearch(String query, String key, long token) throws IOException {
      String url = "https://restapi.amap.com/v5/place/text?key=" + enc(key) + "&keywords=" + enc(query) + "&page_size=1";
      JsonObject root = this.getJson(url, token);
      if (!"1".equals(str(root, "status"))) return null;
      JsonArray pois = array(root, "pois");
      if (pois.isEmpty() || !pois.get(0).isJsonObject()) return null;
      return amapPoi(pois.get(0).getAsJsonObject());
   }

   private List<Geocoder.Suggestion> amapTips(String query, String key, long token) throws IOException {
      String url = "https://restapi.amap.com/v3/assistant/inputtips?key=" + enc(key) + "&keywords=" + enc(query) + "&datatype=all";
      JsonObject root = this.getJson(url, token);
      if (!"1".equals(str(root, "status"))) return List.of();
      ArrayList<Geocoder.Suggestion> out = new ArrayList<>();
      for (JsonElement element : array(root, "tips")) {
         if (!element.isJsonObject()) continue;
         JsonObject tip = element.getAsJsonObject();
         String location = str(tip, "location");
         double[] gcj = parseLonLat(location);
         if (gcj == null) continue;
         SlippyMapPoint wgs = CoordinateAdapters.fromGcj02(gcj[1], gcj[0]);
         String name = str(tip, "name");
         String district = str(tip, "district");
         String address = str(tip, "address");
         String context = joinContext(district, address);
         out.add(new Geocoder.Suggestion(name, context, wgs.getLatitude(), wgs.getLongitude()));
         if (out.size() >= MAX_RESULTS) break;
      }
      return out;
   }

   private static Geocoder.Suggestion amapPoi(JsonObject poi) {
      double[] gcj = parseLonLat(str(poi, "location"));
      if (gcj == null) return null;
      SlippyMapPoint wgs = CoordinateAdapters.fromGcj02(gcj[1], gcj[0]);
      String name = str(poi, "name");
      String context = joinContext(str(poi, "pname"), str(poi, "cityname"), str(poi, "adname"));
      return new Geocoder.Suggestion(name, context, wgs.getLatitude(), wgs.getLongitude());
   }

   private JsonObject getJson(String url, long token) throws IOException {
      if (!this.requests.isCurrent(token)) throw cancelled();
      try {
         URI uri = URI.create(url);
         DataHttpTransport.Response response = DataHttpTransport.get(
            uri, this.requests, token, 3500, 6500, MAX_RESPONSE_BYTES,
            "TellusMinimap/0.0.1 (Minecraft Mod; smart search)", AtlasGatewayAuth.headers(uri, Map.of("Accept", "application/json"))
         );
         int status = response.status();
         if (status == 429) throw new GeocoderException(GeocoderException.Reason.RATE_LIMITED, status, "search rate limited");
         if (status >= 500) throw new GeocoderException(GeocoderException.Reason.SERVER_ERROR, status, "search server error");
         if (status != 200) throw new IOException("HTTP " + status);
         JsonElement parsed = JsonParser.parseString(response.utf8());
         if (!parsed.isJsonObject()) throw new IOException("invalid search JSON");
         return parsed.getAsJsonObject();
      } catch (DataHttpTransport.RequestCancelledException cancelled) {
         throw cancelled();
      } catch (GeocoderException e) {
         throw e;
      } catch (SocketTimeoutException timeout) {
         throw new GeocoderException(GeocoderException.Reason.TIMEOUT, "search request timed out", timeout);
      } catch (UnknownHostException | ConnectException offline) {
         throw new GeocoderException(GeocoderException.Reason.OFFLINE, "search service unreachable", offline);
      } catch (RuntimeException invalid) {
         throw new IOException("invalid search response", invalid);
      }
   }

   private static void appendResults(JsonObject root, List<Geocoder.Suggestion> output, Set<ResultKey> seen) {
      for (JsonElement element : array(root, "results")) {
         if (!element.isJsonObject()) continue;
         JsonObject o = element.getAsJsonObject();
         try {
            double lat = o.get("latitude").getAsDouble();
            double lon = o.get("longitude").getAsDouble();
            if (!Double.isFinite(lat) || !Double.isFinite(lon)) continue;
            String name = str(o, "name");
            if (name.isBlank()) name = str(o, "display_name");
            String context = hierarchy(o);
            add(output, seen, new Geocoder.Suggestion(name, context, lat, lon));
         } catch (RuntimeException ignored) {}
      }
   }

   private static Geocoder.Suggestion firstResult(JsonObject root) {
      ArrayList<Geocoder.Suggestion> list = new ArrayList<>();
      appendResults(root, list, new LinkedHashSet<>());
      return list.isEmpty() ? null : list.get(0);
   }

   private static void add(List<Geocoder.Suggestion> output, Set<ResultKey> seen, Geocoder.Suggestion value) {
      ResultKey key = new ResultKey(Math.round(value.latitude() * 10000.0), Math.round(value.longitude() * 10000.0), value.displayName().toLowerCase(Locale.ROOT));
      if (seen.add(key)) output.add(value);
   }
   private static Geocoder.Suggestion[] resultArray(List<Geocoder.Suggestion> results) {
      return results.stream().limit(MAX_RESULTS).toArray(Geocoder.Suggestion[]::new);
   }

   private static String hierarchy(JsonObject o) {
      LinkedHashSet<String> parts = new LinkedHashSet<>();
      for (String key : new String[]{"continent", "country", "admin1", "admin2", "admin3", "town", "village"}) {
         String value = str(o, key); if (!value.isBlank()) parts.add(value);
      }
      return String.join(" / ", parts);
   }
   private static String joinContext(String first, String... context) {
      LinkedHashSet<String> parts = new LinkedHashSet<>();
      if (!clean(first).isBlank()) parts.add(clean(first));
      for (String value : context) if (!clean(value).isBlank()) parts.add(clean(value));
      if (parts.isEmpty()) return "";
      String name = parts.iterator().next();
      parts.remove(name);
      return parts.isEmpty() ? name : name + " · " + String.join(" / ", parts);
   }
   private static double[] parseLonLat(String value) {
      try {
         String[] parts = value.split(",");
         if (parts.length != 2) return null;
         double lon = Double.parseDouble(parts[0]), lat = Double.parseDouble(parts[1]);
         return Double.isFinite(lat) && Double.isFinite(lon) ? new double[]{lon, lat} : null;
      } catch (RuntimeException ignored) { return null; }
   }
   private static JsonArray array(JsonObject root, String key) { JsonElement e = root == null ? null : root.get(key); return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray(); }
   private static String str(JsonObject root, String key) { try { return root != null && root.has(key) && !root.get(key).isJsonNull() ? root.get(key).getAsString().trim() : ""; } catch (RuntimeException ignored) { return ""; } }
   private static double number(JsonObject root, String key, double fallback) { try { JsonElement e = root == null ? null : root.get(key); return e != null && e.isJsonPrimitive() ? e.getAsDouble() : fallback; } catch (RuntimeException ignored) { return fallback; } }
   private static String firstNonBlank(String... values) { if (values != null) for (String value : values) if (!clean(value).isBlank()) return clean(value); return ""; }
   private static String firstDisplayPart(String value) { String clean = clean(value); int comma = clean.indexOf(','); return comma > 0 ? clean.substring(0, comma).trim() : clean; }
   private static String languageCode() { try { String v = Minecraft.getInstance().getLanguageManager().getSelected(); if (v != null && !v.isBlank()) return v; } catch (RuntimeException ignored) {} return Locale.getDefault().toLanguageTag(); }
   private static String trimSlash(String value) { String v = clean(value); while (v.endsWith("/")) v = v.substring(0, v.length() - 1); return v; }
   private static String clean(String value) { return value == null ? "" : value.trim(); }
   private static String enc(String value) { return URLEncoder.encode(clean(value), StandardCharsets.UTF_8); }
   private static GeocoderException cancelled() { return new GeocoderException(GeocoderException.Reason.CANCELLED, "search cancelled"); }
   private record ResultKey(long lat, long lon, String label) {}
}
