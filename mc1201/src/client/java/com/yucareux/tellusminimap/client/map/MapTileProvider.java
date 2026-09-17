package com.yucareux.tellusminimap.client.map;

import com.yucareux.tellusminimap.client.widget.map.SlippyMapTilePos;
import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

public record MapTileProvider(
   String id,
   String name,
   String urlTemplate,
   String overlayUrlTemplate,
   String attribution,
   int minZoom,
   int maxZoom,
   CoordinateSystem coordinateSystem,
   boolean requiresApiKey,
   String apiKeyConfigName
) {
   private static final Pattern SAFE_ID = Pattern.compile("[a-z0-9_.-]+");

   public MapTileProvider(
      String id,
      String name,
      String urlTemplate,
      String attribution,
      int minZoom,
      int maxZoom,
      CoordinateSystem coordinateSystem,
      boolean requiresApiKey,
      String apiKeyConfigName
   ) {
      this(id, name, urlTemplate, "", attribution, minZoom, maxZoom, coordinateSystem, requiresApiKey, apiKeyConfigName);
   }

   public MapTileProvider {
      id = normalizeId(id);
      name = requireText(name, "name");
      urlTemplate = requireText(urlTemplate, "urlTemplate");
      overlayUrlTemplate = Objects.requireNonNullElse(overlayUrlTemplate, "").trim();
      attribution = Objects.requireNonNullElse(attribution, "");
      coordinateSystem = Objects.requireNonNullElse(coordinateSystem, CoordinateSystem.WGS84_WEB_MERCATOR);
      apiKeyConfigName = Objects.requireNonNullElse(apiKeyConfigName, "");

      if (minZoom < 0) {
         throw new IllegalArgumentException("minZoom cannot be negative");
      }

      if (maxZoom < minZoom) {
         throw new IllegalArgumentException("maxZoom cannot be lower than minZoom");
      }
   }

   public URI tileUri(SlippyMapTilePos pos, String apiKey) {
      return this.tileUri(pos, apiKey, this.currentObservationDate());
   }

   public URI tileUri(SlippyMapTilePos pos, String apiKey, LocalDate observationDate) {
      return this.templateUri(this.urlTemplate, pos, apiKey, observationDate);
   }

   public URI overlayTileUri(SlippyMapTilePos pos, String apiKey) {
      return this.overlayTileUri(pos, apiKey, this.currentObservationDate());
   }

   public URI overlayTileUri(SlippyMapTilePos pos, String apiKey, LocalDate observationDate) {
      if (this.overlayUrlTemplate.isBlank()) {
         return null;
      }

      return this.templateUri(this.overlayUrlTemplate, pos, apiKey, observationDate);
   }

   public boolean hasOverlay() {
      return !this.overlayUrlTemplate.isBlank();
   }

   /** Whether the tile URL changes with the UTC observation date. */
   public boolean timeAware() {
      return this.urlTemplate.contains("{date") || this.overlayUrlTemplate.contains("{date");
   }

   /** Stable observation date used by one cache backend/session. */
   public LocalDate currentObservationDate() {
      return configuredObservationDate();
   }

   /** True when this provider can be used with the current client configuration. */
   public boolean configured() {
      if (!this.requiresApiKey) return true;
      if (this.apiKeyConfigName.isBlank()) return false;
      return !MapApiKeyStore.resolve(this.apiKeyConfigName).isBlank();
   }

   public int clampZoom(int zoom) {
      return Math.max(this.minZoom, Math.min(this.maxZoom, zoom));
   }

   private URI templateUri(String template, SlippyMapTilePos pos, String apiKey, LocalDate observationDate) {
      Objects.requireNonNull(pos, "pos");
      String key = Objects.requireNonNullElse(apiKey, "");
      if (this.requiresApiKey && key.isBlank()) {
         throw new IllegalStateException("Map tile provider '" + this.id + "' requires API key config '" + this.apiKeyConfigName + "'");
      }

      String subdomain = Integer.toString(Math.floorMod(pos.getX() + pos.getY() + pos.getZoom(), 4) + 1);
      LocalDate stableObservationDate = Objects.requireNonNullElseGet(observationDate, MapTileProvider::configuredObservationDate);
      String url = template
         .replace("{z}", Integer.toString(pos.getZoom()))
         .replace("{x}", Integer.toString(pos.getX()))
         .replace("{y}", Integer.toString(pos.getY()))
         .replace("{s}", subdomain)
         .replace("{date}", stableObservationDate.toString())
         .replace("{date-1}", stableObservationDate.minusDays(1L).toString())
         .replace("{date-2}", stableObservationDate.minusDays(2L).toString())
         .replace("{bbox4326}", tileBbox4326(pos))
         .replace("{bbox3857}", tileBbox3857(pos))
         .replace("{tmsY}", Integer.toString(tmsY(pos)))
         .replace("{-y}", Integer.toString(tmsY(pos)))
         .replace("{key}", key);
      return URI.create(url);
   }


   /** TMS Y coordinate for providers whose vertical tile origin is at the bottom. */
   private static int tmsY(SlippyMapTilePos pos) {
      long tiles = 1L << pos.getZoom();
      long value = tiles - 1L - pos.getY();
      if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
         throw new IllegalArgumentException("TMS tile Y is outside integer range at zoom " + pos.getZoom());
      }
      return (int)value;
   }

   /** EPSG:3857 BBOX in meters for WMS providers using the standard XYZ Web-Mercator grid. */
   private static String tileBbox3857(SlippyMapTilePos pos) {
      final double originShift = 20037508.342789244;
      double n = Math.scalb(1.0, pos.getZoom());
      double tileSpan = (originShift * 2.0) / n;
      double west = -originShift + pos.getX() * tileSpan;
      double east = west + tileSpan;
      double north = originShift - pos.getY() * tileSpan;
      double south = north - tileSpan;
      return String.format(Locale.ROOT, "%.3f,%.3f,%.3f,%.3f", west, south, east, north);
   }

   /** WMS 1.1.1 longitude/latitude BBOX for a standard Web-Mercator XYZ tile. */
   private static String tileBbox4326(SlippyMapTilePos pos) {
      double n = Math.scalb(1.0, pos.getZoom());
      double west = pos.getX() / n * 360.0 - 180.0;
      double east = (pos.getX() + 1.0) / n * 360.0 - 180.0;
      double north = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * pos.getY() / n))));
      double south = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * (pos.getY() + 1.0) / n))));
      return String.format(Locale.ROOT, "%.8f,%.8f,%.8f,%.8f", west, south, east, north);
   }

   /**
    * Date used by time-aware tile products (for example NASA GIBS). It can be pinned for
    * reproducible screenshots/tests with -Dtellusminimap.map.observationDate=YYYY-MM-DD.
    */
   private static LocalDate configuredObservationDate() {
      String configured = System.getProperty("tellusminimap.map.observationDate", "").trim();
      if (!configured.isBlank()) {
         try {
            return LocalDate.parse(configured);
         } catch (RuntimeException ignored) {
            // Invalid user override falls back to UTC today instead of breaking map rendering.
         }
      }
      return LocalDate.now(ZoneOffset.UTC);
   }

   private static String normalizeId(String rawId) {
      String value = requireText(rawId, "id").toLowerCase(Locale.ROOT);
      if (!SAFE_ID.matcher(value).matches()) {
         throw new IllegalArgumentException("Map tile provider id must only contain lowercase letters, numbers, underscore, dash, or dot: " + rawId);
      }

      return value;
   }

   private static String requireText(String value, String name) {
      if (value == null || value.isBlank()) {
         throw new IllegalArgumentException("Map tile provider " + name + " cannot be blank");
      }

      return value;
   }
}
