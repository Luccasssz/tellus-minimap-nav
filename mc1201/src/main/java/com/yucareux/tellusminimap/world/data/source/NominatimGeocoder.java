package com.yucareux.tellusminimap.world.data.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import com.yucareux.tellusminimap.diagnostics.DataSourceOutcome;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Nominatim geocoder with bounded retries, structured errors and active cancellation. */
public class NominatimGeocoder implements Geocoder {
   private static final int CONNECT_TIMEOUT_MS = intProperty("tellusminimap.geocoder.connectTimeoutMs", 5000, 1000, 60000);
   private static final int READ_TIMEOUT_MS = intProperty("tellusminimap.geocoder.readTimeoutMs", 12000, 1000, 120000);
   private static final int TIMEOUT_RETRIES = 1;
   private static final int RETRY_BACKOFF_MS = 300;
   private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
   private static final int MAX_SUBMITTED_RESULTS = 12;

   /**
    * JSONv2 address types that represent geographic/administrative places rather than POIs.
    * Submitted search may show several of these to the player; none is accepted automatically.
    */
   private static final Set<String> PLACE_ADDRESS_TYPES = Set.of(
      "country", "state", "region", "province", "state_district", "county", "municipality", "borough", "district",
      "city", "town", "township", "village", "hamlet", "suburb", "neighbourhood", "neighborhood", "quarter",
      "locality", "administrative", "island", "islet"
   );

   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();

   /**
    * A free-text Nominatim lookup is inherently ambiguous. Tellus therefore never converts it to a
    * coordinate through {@link #get(String)}. Call {@link #searchSubmitted(String, int)} and let the
    * player explicitly choose a contextual candidate instead.
    */
   @Override
   public double[] get(String place) {
      return null;
   }

   /**
    * Executes a one-shot, player-submitted place search. This is deliberately not autocomplete.
    * Results are address-layer geographic candidates and retain the full display context needed
    * to disambiguate repeated names.
    */
   public Geocoder.Suggestion[] searchSubmitted(String place, int requestedLimit) throws IOException {
      String query = place == null ? "" : place.trim();
      if (query.isBlank()) return new Geocoder.Suggestion[0];
      int limit = Math.max(1, Math.min(MAX_SUBMITTED_RESULTS, requestedLimit));
      JsonElement result = this.query(query, limit, "submitted-search");
      if (!result.isJsonArray()) {
         throw new GeocoderException(GeocoderException.Reason.INVALID_RESPONSE, "Nominatim response was not an array");
      }

      JsonArray array = result.getAsJsonArray();
      java.util.ArrayList<Geocoder.Suggestion> out = new java.util.ArrayList<>();
      LinkedHashSet<String> seen = new LinkedHashSet<>();
      for (JsonElement element : array) {
         if (!element.isJsonObject()) continue;
         JsonObject object = element.getAsJsonObject();
         String addressType = text(object, "addresstype").toLowerCase(Locale.ROOT);
         if (!PLACE_ADDRESS_TYPES.contains(addressType)) continue;
         double latitude = number(object, "lat", Double.NaN);
         double longitude = number(object, "lon", Double.NaN);
         if (!validCoordinate(latitude, longitude)) continue;

         String displayName = text(object, "name");
         String fullDisplayName = text(object, "display_name");
         if (displayName.isBlank()) displayName = firstDisplayPart(fullDisplayName);
         if (displayName.isBlank()) continue;
         String context = displayContext(displayName, fullDisplayName);
         String key = Math.round(latitude * 1_000_000.0) + ":" + Math.round(longitude * 1_000_000.0) + ":" + displayName.toLowerCase(Locale.ROOT);
         if (seen.add(key)) out.add(new Geocoder.Suggestion(displayName, context, latitude, longitude));
         if (out.size() >= limit) break;
      }
      return out.toArray(Geocoder.Suggestion[]::new);
   }

   /**
    * The public Nominatim service explicitly disallows client-side autocomplete. Smart search
    * uses the bundled gazetteer and optional Atlas/provider autocomplete instead.
    */
   @Override
   public Geocoder.Suggestion[] suggest(String place) {
      return new Geocoder.Suggestion[0];
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }

   private JsonElement query(String place, int limit, String operation) throws IOException {
      String encodedPlace = URLEncoder.encode(place, StandardCharsets.UTF_8);
      URI uri = NominatimEndpoint.resolve(String.format(
         Locale.ROOT,
         "/search?format=jsonv2&addressdetails=1&extratags=1&namedetails=1&layer=address&limit=%d&q=%s",
         limit,
         encodedPlace
      ));
      DataSourceDiagnostics.Span span = DataSourceDiagnostics.get().start(DataSourceKind.GEOCODING, operation, "query-length=" + place.length());
      IOException lastError = null;
      long cancellationToken = this.requests.generation();
      try {
         for (int attempt = 0; attempt <= TIMEOUT_RETRIES; attempt++) {
            if (Thread.currentThread().isInterrupted() || !this.requests.isCurrent(cancellationToken)) {
               GeocoderException cancelled = new GeocoderException(GeocoderException.Reason.CANCELLED, "Geocoder request cancelled");
               span.finish(DataSourceOutcome.CANCELLED, cancelled, cancelled.getMessage());
               throw cancelled;
            }
            NominatimRequestLimiter.awaitPermit();
            if (Thread.currentThread().isInterrupted() || !this.requests.isCurrent(cancellationToken)) {
               GeocoderException cancelled = new GeocoderException(GeocoderException.Reason.CANCELLED, "Geocoder request cancelled");
               span.finish(DataSourceOutcome.CANCELLED, cancelled, cancelled.getMessage());
               throw cancelled;
            }
            try {
               DataHttpTransport.Response response = DataHttpTransport.get(
                  uri, this.requests, cancellationToken, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_RESPONSE_BYTES,
                  "TellusMinimap/0.0.1 (Minecraft Mod)", java.util.Map.of("Accept", "application/json")
               );
               int status = response.status();
               span.httpStatus(status);
               if (status == 429) {
                  throw new GeocoderException(GeocoderException.Reason.RATE_LIMITED, status, "Nominatim rate limited the request");
               }
               if (status >= 500) {
                  throw new GeocoderException(GeocoderException.Reason.SERVER_ERROR, status, "Nominatim server returned HTTP " + status);
               }
               if (status != 200) {
                  throw new GeocoderException(GeocoderException.Reason.HTTP_ERROR, status, "Nominatim returned HTTP " + status);
               }
               JsonElement parsed = JsonParser.parseString(response.utf8());
               span.success("results received");
               return parsed;
            } catch (SocketTimeoutException timeout) {
               lastError = timeout;
               if (attempt >= TIMEOUT_RETRIES) {
                  GeocoderException failure = new GeocoderException(GeocoderException.Reason.TIMEOUT, 0, "Nominatim request timed out", timeout);
                  span.finish(DataSourceOutcome.TIMEOUT, failure, failure.getMessage());
                  throw failure;
               }
               sleepBackoff();
            } catch (UnknownHostException | ConnectException offline) {
               GeocoderException failure = new GeocoderException(GeocoderException.Reason.OFFLINE, 0, "Geocoding service is unreachable", offline);
               span.finish(DataSourceOutcome.IO_ERROR, failure, failure.getMessage());
               throw failure;
            } catch (GeocoderException structured) {
               DataSourceOutcome outcome = structured.reason() == GeocoderException.Reason.RATE_LIMITED
                  ? DataSourceOutcome.RATE_LIMITED
                  : structured.reason() == GeocoderException.Reason.SERVER_ERROR || structured.reason() == GeocoderException.Reason.HTTP_ERROR
                     ? DataSourceOutcome.HTTP_ERROR
                     : DataSourceOutcome.FAILED;
               span.finish(outcome, structured, structured.getMessage());
               throw structured;
            } catch (IOException io) {
               if (Thread.currentThread().isInterrupted() || !this.requests.isCurrent(cancellationToken)) {
                  GeocoderException cancelled = new GeocoderException(
                     GeocoderException.Reason.CANCELLED, 0, "Geocoder request cancelled", io
                  );
                  span.finish(DataSourceOutcome.CANCELLED, cancelled, cancelled.getMessage());
                  throw cancelled;
               }
               lastError = io;
               if (attempt >= TIMEOUT_RETRIES) {
                  GeocoderException failure = new GeocoderException(
                     GeocoderException.Reason.UNKNOWN, 0, "Geocoding request failed", io
                  );
                  span.finish(DataSourceOutcome.IO_ERROR, failure, failure.getMessage());
                  throw failure;
               }
               sleepBackoff();
            }
         }
      } catch (GeocoderException structured) {
         DataSourceOutcome outcome = structured.reason() == GeocoderException.Reason.CANCELLED
            ? DataSourceOutcome.CANCELLED
            : structured.reason() == GeocoderException.Reason.TIMEOUT
               ? DataSourceOutcome.TIMEOUT
               : structured.reason() == GeocoderException.Reason.RATE_LIMITED
                  ? DataSourceOutcome.RATE_LIMITED
                  : DataSourceOutcome.IO_ERROR;
         span.finish(outcome, structured, structured.getMessage());
         throw structured;
      } catch (IOException io) {
         boolean cancelled = Thread.currentThread().isInterrupted() || !this.requests.isCurrent(cancellationToken);
         GeocoderException failure = new GeocoderException(
            cancelled ? GeocoderException.Reason.CANCELLED : GeocoderException.Reason.UNKNOWN,
            0, cancelled ? "Geocoder request cancelled" : "Geocoding request failed", io
         );
         span.finish(cancelled ? DataSourceOutcome.CANCELLED : DataSourceOutcome.IO_ERROR, failure, failure.getMessage());
         throw failure;
      } catch (RuntimeException invalid) {
         GeocoderException failure = new GeocoderException(GeocoderException.Reason.INVALID_RESPONSE, 0, "Invalid geocoder response", invalid);
         span.finish(DataSourceOutcome.INVALID_DATA, failure, failure.getMessage());
         throw failure;
      }
      GeocoderException failure = new GeocoderException(GeocoderException.Reason.UNKNOWN, 0, "Geocoder query failed", lastError);
      span.finish(DataSourceOutcome.FAILED, failure, failure.getMessage());
      throw failure;
   }

   private static String displayContext(String displayName, String fullDisplayName) {
      if (fullDisplayName == null || fullDisplayName.isBlank()) return "";
      String full = fullDisplayName.trim();
      String name = displayName == null ? "" : displayName.trim();
      if (!name.isBlank() && full.regionMatches(true, 0, name, 0, name.length())) {
         int index = name.length();
         while (index < full.length() && (full.charAt(index) == ',' || Character.isWhitespace(full.charAt(index)))) index++;
         if (index < full.length()) return full.substring(index).trim();
      }
      return full;
   }

   private static String firstDisplayPart(String value) {
      if (value == null) return "";
      String clean = value.trim();
      int comma = clean.indexOf(',');
      return (comma >= 0 ? clean.substring(0, comma) : clean).trim();
   }

   private static String text(JsonObject object, String key) {
      try {
         JsonElement value = object == null ? null : object.get(key);
         return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : "";
      } catch (RuntimeException ignored) {
         return "";
      }
   }

   private static double number(JsonObject object, String key, double fallback) {
      try {
         JsonElement value = object == null ? null : object.get(key);
         return value != null && value.isJsonPrimitive() ? value.getAsDouble() : fallback;
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }

   private static boolean validCoordinate(double latitude, double longitude) {
      return Double.isFinite(latitude) && Double.isFinite(longitude)
         && latitude >= -85.05112878 && latitude <= 85.05112878
         && longitude >= -180.0 && longitude <= 180.0;
   }

   private static void sleepBackoff() throws IOException {
      try {
         Thread.sleep(RETRY_BACKOFF_MS);
      } catch (InterruptedException interrupted) {
         Thread.currentThread().interrupt();
         throw new GeocoderException(GeocoderException.Reason.CANCELLED, 0, "Geocoder retry interrupted", interrupted);
      }
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }
}
