package com.yucareux.tellusminimap.client.atlas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/** Nearby Wikipedia lookup using MediaWiki geosearch + extracts + pageimages in one request. */
public final class WikimediaKnowledgeProvider implements GeoKnowledgeProvider {
   private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   // Nearby discovery and exact administrative-title lookups must not share one serial lane.
   // Otherwise a slow geosearch can keep the correct county/district lookup queued until the
   // encyclopedia grace period has already expired.
   private final DataAsyncScheduler.SerialExecutor nearbyExecutor = DataAsyncScheduler.serialInteractive("wikimedia-knowledge-nearby");
   private final DataAsyncScheduler.SerialExecutor titleExecutor = DataAsyncScheduler.serialInteractive("wikimedia-knowledge-title");

   @Override
   public CompletableFuture<Optional<GeoArticle>> findNearest(double latitude, double longitude, String language) {
      if (!validCoordinate(latitude, longitude)) return CompletableFuture.completedFuture(Optional.empty());
      String lang = normalizeLanguage(language);
      long cancellationToken = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> {
            try {
               this.checkCancelled(cancellationToken);
               Optional<GeoArticle> result = this.fetch(latitude, longitude, lang, cancellationToken);
               if (result.isEmpty() && !"en".equals(lang)) {
                  this.checkCancelled(cancellationToken);
                  result = this.fetch(latitude, longitude, "en", cancellationToken);
               }
               return result;
            } catch (CancellationException cancelled) {
               throw cancelled;
            } catch (Exception error) {
               TellusMinimap.LOGGER.debug("Wikimedia nearby lookup failed: {}", error.getMessage());
               return Optional.empty();
            }
         }, this.nearbyExecutor);
      } catch (RejectedExecutionException busy) {
         TellusMinimap.LOGGER.debug("Wikimedia encyclopedia queue is full; dropping lookup");
         return CompletableFuture.completedFuture(Optional.empty());
      }
   }

   /** Query a known encyclopedia title directly, with redirect support and a one-result search fallback. */
   public CompletableFuture<Optional<GeoArticle>> findByTitle(
      String title, double latitude, double longitude, String language
   ) {
      String requested = title == null ? "" : title.trim();
      if (requested.isBlank() || !validCoordinate(latitude, longitude)) return CompletableFuture.completedFuture(Optional.empty());
      String lang = normalizeLanguage(language);
      long cancellationToken = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> {
            try {
               List<String> variants = GeoTitleAliases.lookupVariants(requested);
               for (String variant : variants) {
                  this.checkCancelled(cancellationToken);
                  Optional<GeoArticle> result = this.fetchTitle(variant, latitude, longitude, lang, cancellationToken, true);
                  if (result.isPresent() && GeoTitleAliases.requestedCanResolveTo(requested, result.get().title())) return result;
               }
               if (!"en".equals(lang)) {
                  for (String variant : variants) {
                     this.checkCancelled(cancellationToken);
                     Optional<GeoArticle> result = this.fetchTitle(variant, latitude, longitude, "en", cancellationToken, true);
                     if (result.isPresent() && GeoTitleAliases.requestedCanResolveTo(requested, result.get().title())) return result;
                  }
               }
               return Optional.<GeoArticle>empty();
            } catch (CancellationException cancelled) {
               throw cancelled;
            } catch (Exception error) {
               TellusMinimap.LOGGER.debug("Wikimedia title lookup failed for '{}': {}", requested, error.getMessage());
               return Optional.empty();
            }
         }, this.titleExecutor);
      } catch (RejectedExecutionException busy) {
         return CompletableFuture.completedFuture(Optional.empty());
      }
   }

   /** Best-effort image enrichment for an article produced by another provider. */
   public CompletableFuture<GeoArticle> enrichNearbyImage(GeoArticle base, double latitude, double longitude) {
      if (base == null || base.hasImage() || !validCoordinate(latitude, longitude)) {
         return CompletableFuture.completedFuture(base);
      }
      long cancellationToken = this.requests.generation();
      try {
         return CompletableFuture.supplyAsync(() -> {
            try {
               this.checkCancelled(cancellationToken);
               ImageMetadata image = this.fetchNearbyCommonsImage(latitude, longitude, cancellationToken);
               if (image.thumbnailUrl().isBlank()) return base;
               return new GeoArticle(
                  base.id(), base.title(), base.description(), base.summary(),
                  base.latitude(), base.longitude(), base.matchDistanceMeters(),
                  image.thumbnailUrl(), image.caption(), image.author(), image.license(),
                  base.sourceName(), base.sourceUrl(), base.facts()
               );
            } catch (CancellationException cancelled) {
               throw cancelled;
            } catch (RuntimeException ignored) {
               return base;
            }
         }, this.nearbyExecutor);
      } catch (RejectedExecutionException busy) {
         return CompletableFuture.completedFuture(base);
      }
   }

   private Optional<GeoArticle> fetch(double latitude, double longitude, String language, long cancellationToken) throws IOException {
      String origin = wikiOrigin(language);
      String params = "action=query&format=json&formatversion=2"
         + "&generator=geosearch&ggsnamespace=0&ggslimit=8&ggsradius=10000&ggsprimary=primary"
         + "&ggscoord=" + enc(String.format(Locale.ROOT, "%.6f|%.6f", latitude, longitude))
         + "&prop=coordinates%7Cpageprops%7Cpageimages%7Cpageterms%7Cextracts%7Cinfo"
         + "&coprimary=primary&ppprop=disambiguation%7Cwikibase_item&piprop=thumbnail%7Cname&pithumbsize=640&wbptterms=description"
         + "&exintro=1&explaintext=1&exchars=1200&inprop=url";
      URI uri = wikiApiUri(language, params);
      JsonObject root = this.readJson(uri, cancellationToken);
      if (!root.has("query")) return Optional.empty();
      JsonArray pages = root.getAsJsonObject("query").getAsJsonArray("pages");
      if (pages == null || pages.isEmpty()) return Optional.empty();

      JsonObject page = null;
      int bestIndex = Integer.MAX_VALUE;
      for (JsonElement element : pages) {
         if (!element.isJsonObject()) continue;
         JsonObject candidate = element.getAsJsonObject();
         if (isDisambiguationPage(candidate) || primaryCoordinate(candidate) == null) continue;
         int index = intValue(candidate, "index", Integer.MAX_VALUE);
         if (page == null || index < bestIndex) {
            page = candidate;
            bestIndex = index;
         }
      }
      if (page == null) return Optional.empty();

      String title = stringValue(page, "title");
      String summary = cleanText(stringValue(page, "extract"));
      String description = "";
      JsonObject terms = objectValue(page, "terms");
      if (terms != null && terms.has("description") && terms.get("description").isJsonArray()) {
         JsonArray values = terms.getAsJsonArray("description");
         if (!values.isEmpty()) description = values.get(0).getAsString();
      }
      String imageUrl = "";
      JsonObject thumbnail = objectValue(page, "thumbnail");
      if (thumbnail != null) imageUrl = stringValue(thumbnail, "source");
      // Lead-image metadata is intentionally not fetched here. Article text is the interactive
      // critical path; GeoMediaService enriches attribution and additional imagery separately.
      ImageMetadata imageMetadata = ImageMetadata.EMPTY;
      double[] coordinate = primaryCoordinate(page);
      if (coordinate == null) return Optional.empty();
      double articleLat = coordinate[0];
      double articleLon = coordinate[1];
      String pageUrl = stringValue(page, "fullurl");
      if (pageUrl.isBlank() && !title.isBlank()) pageUrl = origin + "/wiki/" + encPath(title.replace(' ', '_'));
      if (title.isBlank()) return Optional.empty();
      double matchDistanceMeters = haversineMeters(latitude, longitude, articleLat, articleLon);
      return Optional.of(new GeoArticle(
         "wikipedia:" + intValue(page, "pageid", 0), title, description, summary,
         articleLat, articleLon, matchDistanceMeters, imageUrl, imageMetadata.caption(), imageMetadata.author(), imageMetadata.license(), "Wikipedia", pageUrl, List.of()
      ));
   }


   private Optional<GeoArticle> fetchTitle(
      String requestedTitle, double latitude, double longitude, String language, long cancellationToken, boolean allowSearch
   ) throws IOException {
      String origin = wikiOrigin(language);
      String params = "action=query&format=json&formatversion=2&redirects=1"
         + "&prop=coordinates%7Cpageprops%7Cpageimages%7Cpageterms%7Cextracts%7Cinfo"
         + "&coprimary=primary&ppprop=disambiguation%7Cwikibase_item&piprop=thumbnail%7Cname&pithumbsize=640&wbptterms=description"
         + "&exintro=1&explaintext=1&exchars=1200&inprop=url&titles=" + enc(requestedTitle);
      JsonObject root = this.readJson(wikiApiUri(language, params), cancellationToken);
      JsonObject query = objectValue(root, "query");
      JsonArray pages = query != null && query.has("pages") && query.get("pages").isJsonArray() ? query.getAsJsonArray("pages") : null;
      if (pages != null) {
         for (JsonElement element : pages) {
            if (!element.isJsonObject()) continue;
            JsonObject page = element.getAsJsonObject();
            if (page.has("missing")) continue;
            Optional<GeoArticle> parsed = this.articleFromPage(page, latitude, longitude, language, cancellationToken, false);
            if (parsed.isPresent()) return parsed;
         }
      }
      if (!allowSearch) return Optional.empty();
      String searchParams = "action=query&format=json&formatversion=2&list=search&srlimit=5&srnamespace=0&srsearch=" + enc(requestedTitle);
      JsonObject searchRoot = this.readJson(wikiApiUri(language, searchParams), cancellationToken);
      JsonObject searchQuery = objectValue(searchRoot, "query");
      JsonArray results = searchQuery != null && searchQuery.has("search") && searchQuery.get("search").isJsonArray()
         ? searchQuery.getAsJsonArray("search") : null;
      if (results == null || results.isEmpty()) return Optional.empty();
      for (JsonElement resultElement : results) {
         if (!resultElement.isJsonObject()) continue;
         String foundTitle = stringValue(resultElement.getAsJsonObject(), "title");
         if (foundTitle.isBlank() || !GeoTitleAliases.requestedCanResolveTo(requestedTitle, foundTitle)) continue;
         Optional<GeoArticle> resolved = this.fetchTitle(foundTitle, latitude, longitude, language, cancellationToken, false);
         if (resolved.isPresent()) return resolved;
      }
      return Optional.empty();
   }

   private Optional<GeoArticle> articleFromPage(
      JsonObject page, double latitude, double longitude, String language, long cancellationToken, boolean nearbyImageFallback
   ) {
      String title = stringValue(page, "title");
      if (title.isBlank() || isDisambiguationPage(page)) return Optional.empty();
      String summary = cleanText(stringValue(page, "extract"));
      String description = "";
      JsonObject terms = objectValue(page, "terms");
      if (terms != null && terms.has("description") && terms.get("description").isJsonArray()) {
         JsonArray values = terms.getAsJsonArray("description");
         if (!values.isEmpty()) description = values.get(0).getAsString();
      }
      String imageUrl = "";
      JsonObject thumbnail = objectValue(page, "thumbnail");
      if (thumbnail != null) imageUrl = stringValue(thumbnail, "source");
      // Lead-image metadata is intentionally not fetched here. Article text is the interactive
      // critical path; GeoMediaService enriches attribution and additional imagery separately.
      ImageMetadata imageMetadata = ImageMetadata.EMPTY;
      double[] coordinate = this.resolvedPageCoordinate(page, cancellationToken);
      // Exact-title lookups may legitimately target administrative articles without a primary
      // coordinate. Preserve them with an unknown distance; GeoKnowledgeService will still require
      // qualified administrative-title/body evidence before accepting repeated local names. Nearby
      // geosearch remains coordinate-required in fetch(), so this cannot turn arbitrary pages into
      // nearby results.
      double articleLat = coordinate == null ? latitude : coordinate[0];
      double articleLon = coordinate == null ? longitude : coordinate[1];
      String pageUrl = stringValue(page, "fullurl");
      if (pageUrl.isBlank()) pageUrl = wikiOrigin(language) + "/wiki/" + encPath(title.replace(' ', '_'));
      double distance = coordinate == null ? Double.POSITIVE_INFINITY
         : haversineMeters(latitude, longitude, articleLat, articleLon);
      return Optional.of(new GeoArticle(
         "wikipedia:" + intValue(page, "pageid", 0), title, description, summary,
         articleLat, articleLon, distance, imageUrl, imageMetadata.caption(), imageMetadata.author(), imageMetadata.license(),
         "Wikipedia", pageUrl, List.of()
      ));
   }


   /**
    * If an article has no lead image, try a small-radius geotagged Commons image search.
    * The radius is intentionally conservative to avoid presenting a distant landmark as if it
    * were the selected place. The encyclopedia UI still shows attribution metadata.
    */
   private ImageMetadata fetchNearbyCommonsImage(double latitude, double longitude, long cancellationToken) {
      try {
         String params = "action=query&format=json&formatversion=2"
            + "&generator=geosearch&ggsnamespace=6&ggslimit=5&ggsradius=1200"
            + "&ggscoord=" + enc(String.format(Locale.ROOT, "%.6f|%.6f", latitude, longitude))
            + "&prop=imageinfo&iiprop=url%7Cextmetadata&iiurlwidth=640";
         JsonObject root = this.readJson(URI.create("https://commons.wikimedia.org/w/api.php?" + params), cancellationToken);
         JsonObject query = objectValue(root, "query");
         if (query == null || !query.has("pages") || !query.get("pages").isJsonArray()) return ImageMetadata.EMPTY;
         JsonArray pages = query.getAsJsonArray("pages");
         for (JsonElement pageElement : pages) {
            if (!pageElement.isJsonObject()) continue;
            JsonObject file = pageElement.getAsJsonObject();
            if (!file.has("imageinfo") || !file.get("imageinfo").isJsonArray()) continue;
            JsonArray infos = file.getAsJsonArray("imageinfo");
            if (infos.isEmpty() || !infos.get(0).isJsonObject()) continue;
            JsonObject info = infos.get(0).getAsJsonObject();
            String thumb = stringValue(info, "thumburl");
            if (thumb.isBlank()) continue;
            JsonObject metadata = objectValue(info, "extmetadata");
            String author = metadataValue(metadata, "Artist");
            String license = metadataValue(metadata, "LicenseShortName");
            String caption = metadataValue(metadata, "ImageDescription");
            if (caption.isBlank()) caption = "Nearby real-world image · Wikimedia Commons";
            return new ImageMetadata(thumb, stripHtml(caption), stripHtml(author), stripHtml(license));
         }
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (Exception ignored) {
         // Image enrichment is best-effort; article text remains usable without it.
      }
      return ImageMetadata.EMPTY;
   }

   private ImageMetadata fetchImageMetadata(String language, String imageName, long cancellationToken) {
      try {
         String params = "action=query&format=json&formatversion=2&prop=imageinfo&iiprop=url%7Cextmetadata&iiurlwidth=640&titles="
            + enc("File:" + imageName);
         JsonObject root = this.readJson(wikiApiUri(language, params), cancellationToken);
         JsonObject query = objectValue(root, "query");
         if (query == null || !query.has("pages") || !query.get("pages").isJsonArray()) return ImageMetadata.EMPTY;
         JsonArray pages = query.getAsJsonArray("pages");
         if (pages.isEmpty() || !pages.get(0).isJsonObject()) return ImageMetadata.EMPTY;
         JsonObject file = pages.get(0).getAsJsonObject();
         if (!file.has("imageinfo") || !file.get("imageinfo").isJsonArray()) return ImageMetadata.EMPTY;
         JsonArray infos = file.getAsJsonArray("imageinfo");
         if (infos.isEmpty() || !infos.get(0).isJsonObject()) return ImageMetadata.EMPTY;
         JsonObject info = infos.get(0).getAsJsonObject();
         String thumb = stringValue(info, "thumburl");
         JsonObject metadata = objectValue(info, "extmetadata");
         String author = metadataValue(metadata, "Artist");
         String license = metadataValue(metadata, "LicenseShortName");
         String caption = metadataValue(metadata, "ImageDescription");
         return new ImageMetadata(thumb, stripHtml(caption), stripHtml(author), stripHtml(license));
      } catch (Exception ignored) {
         return ImageMetadata.EMPTY;
      }
   }


   private static URI wikiApiBase(String language) {
      String configured = ClientConfig.configuredWikimediaApiBase();
      String lang = normalizeLanguage(language);
      String raw = configured == null || configured.isBlank() ? "https://{lang}.wikipedia.org" : configured.trim();
      raw = raw.replace("{lang}", lang);
      try {
         URI base = URI.create(raw);
         if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost() == null || base.getHost().isBlank()) {
            throw new IllegalArgumentException("MediaWiki API base must be https");
         }
         String path = base.getPath() == null ? "" : base.getPath();
         if (path.isBlank() || "/".equals(path)) path = "/w/api.php";
         else if (!path.endsWith("api.php")) path = path.endsWith("/") ? path + "api.php" : path + "/api.php";
         return new URI(base.getScheme(), base.getUserInfo(), base.getHost(), base.getPort(), path, null, null);
      } catch (Exception invalid) {
         return URI.create("https://" + lang + ".wikipedia.org/w/api.php");
      }
   }

   private static URI wikiApiUri(String language, String params) {
      // params is already URL-encoded field-by-field; constructing a URI from decoded components
      // would escape '%' again and break values such as prop=coordinates%7Cextracts.
      return URI.create(wikiApiBase(language).toString() + "?" + params);
   }

   private static String wikiOrigin(String language) {
      URI base = wikiApiBase(language);
      String authority = base.getRawAuthority();
      return base.getScheme() + "://" + authority;
   }

   private static boolean isDisambiguationPage(JsonObject page) {
      JsonObject props = objectValue(page, "pageprops");
      return props != null && props.has("disambiguation");
   }

   /**
    * Resolve the article entity coordinate without guessing from the query point. Some Wikipedia
    * language editions omit a primary coordinate even when the linked Wikidata entity has P625.
    * Recovering that entity coordinate gives the strict identity gate language-independent evidence
    * while still failing closed when the page has no verifiable geographic entity.
    */
   private double[] resolvedPageCoordinate(JsonObject page, long cancellationToken) {
      double[] primary = primaryCoordinate(page);
      if (primary != null) return primary;
      String qid = wikibaseItem(page);
      if (qid.isBlank()) return null;
      try {
         return this.fetchWikidataCoordinate(qid, cancellationToken);
      } catch (CancellationException cancelled) {
         throw cancelled;
      } catch (IOException | RuntimeException error) {
         TellusMinimap.LOGGER.debug("Wikidata coordinate recovery failed for {}: {}", qid, error.getMessage());
         return null;
      }
   }

   private static String wikibaseItem(JsonObject page) {
      JsonObject props = objectValue(page, "pageprops");
      String value = props == null ? "" : stringValue(props, "wikibase_item").trim();
      return value.matches("Q\\d+") ? value : "";
   }

   private double[] fetchWikidataCoordinate(String qid, long cancellationToken) throws IOException {
      String params = "action=wbgetentities&format=json&formatversion=2&props=claims&ids=" + enc(qid);
      JsonObject root = this.readJson(URI.create("https://www.wikidata.org/w/api.php?" + params), cancellationToken);
      return WikidataCoordinateParser.parse(root, qid);
   }

   /** Returns only a finite primary Earth coordinate. Missing coordinates are never synthesized. */
   private static double[] primaryCoordinate(JsonObject page) {
      JsonArray coordinates = page != null && page.has("coordinates") && page.get("coordinates").isJsonArray()
         ? page.getAsJsonArray("coordinates") : null;
      if (coordinates == null || coordinates.isEmpty() || !coordinates.get(0).isJsonObject()) return null;
      JsonObject coordinate = coordinates.get(0).getAsJsonObject();
      String globe = stringValue(coordinate, "globe");
      if (!globe.isBlank() && !"earth".equalsIgnoreCase(globe)) return null;
      double lat = doubleValue(coordinate, "lat", Double.NaN);
      double lon = doubleValue(coordinate, "lon", Double.NaN);
      return validCoordinate(lat, lon) ? new double[]{lat, lon} : null;
   }

   private static String metadataValue(JsonObject metadata, String key) {
      if (metadata == null || !metadata.has(key) || !metadata.get(key).isJsonObject()) return "";
      return stringValue(metadata.getAsJsonObject(key), "value");
   }

   private static String stripHtml(String value) {
      if (value == null || value.isBlank()) return "";
      return value.replaceAll("<[^>]+>", " ").replace("&nbsp;", " ").replace("&amp;", "&").replaceAll("\\s+", " ").trim();
   }

   private record ImageMetadata(String thumbnailUrl, String caption, String author, String license) {
      private static final ImageMetadata EMPTY = new ImageMetadata("", "", "", "");
   }

   private JsonObject readJson(URI uri, long cancellationToken) throws IOException {
      this.checkCancelled(cancellationToken);
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, cancellationToken, 3500, 6500, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; geographic encyclopedia)", Map.of("Accept", "application/json")
      );
      this.checkCancelled(cancellationToken);
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      return JsonParser.parseString(response.utf8()).getAsJsonObject();
   }

   private void checkCancelled(long token) {
      if (!this.requests.isCurrent(token)) {
         throw new CancellationException("Wikimedia knowledge request cancelled");
      }
   }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }

   private static String normalizeLanguage(String language) {
      if (language == null || language.isBlank()) return "en";
      String value = language.toLowerCase(Locale.ROOT).replace('-', '_');
      String base = value.contains("_") ? value.substring(0, value.indexOf('_')) : value;
      return base.matches("[a-z]{2,3}") ? base : "en";
   }

   private static String cleanText(String value) {
      if (value == null) return "";
      return value.replaceAll("\\s+", " ").trim();
   }

   private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
   private static String encPath(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }
   private static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
      double p1 = Math.toRadians(lat1);
      double p2 = Math.toRadians(lat2);
      double dp = Math.toRadians(lat2 - lat1);
      double dl = Math.toRadians(lon2 - lon1);
      double h = Math.sin(dp / 2.0) * Math.sin(dp / 2.0) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2.0) * Math.sin(dl / 2.0);
      return 6371008.8 * 2.0 * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0.0, 1.0 - h)));
   }

   private static boolean validCoordinate(double lat, double lon) { return Double.isFinite(lat) && Double.isFinite(lon) && lat >= -85.05112878 && lat <= 85.05112878 && lon >= -180.0 && lon <= 180.0; }
   private static int intValue(JsonObject o, String key, int fallback) { try { return o.has(key) ? o.get(key).getAsInt() : fallback; } catch (RuntimeException ignored) { return fallback; } }
   private static double doubleValue(JsonObject o, String key, double fallback) { try { return o.has(key) ? o.get(key).getAsDouble() : fallback; } catch (RuntimeException ignored) { return fallback; } }
   private static String stringValue(JsonObject o, String key) { try { return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : ""; } catch (RuntimeException ignored) { return ""; } }
   private static JsonObject objectValue(JsonObject o, String key) { try { return o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null; } catch (RuntimeException ignored) { return null; } }


}
