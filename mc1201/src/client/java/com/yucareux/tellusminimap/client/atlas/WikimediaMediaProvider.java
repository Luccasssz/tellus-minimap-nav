package com.yucareux.tellusminimap.client.atlas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/** Direct Wikimedia discovery used as a last-resort/open-data source even when a gateway exists. */
final class WikimediaMediaProvider implements GeoMediaProvider {
   private static final int MAX_JSON = 3 * 1024 * 1024;
   private static final double EARTH_RADIUS = 6371008.8;
   private static final Set<String> REJECT_WORDS = Set.of(
      "map", "locator", "flag", "coat of arms", "emblem", "logo", "seal", "diagram", "chart",
      "portrait", "selfie", "screenshot", "scan", "signature", "icon", "symbol", "ticket", "menu",
      "地图", "旗帜", "旗幟", "徽章", "徽标", "标志", "標誌", "示意图", "示意圖", "截图", "截圖", "肖像", "自拍"
   );

   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor = DataAsyncScheduler.serialInteractive("wikimedia-media");

   @Override
   public CompletableFuture<GeoMediaSet> find(double latitude, double longitude, String language, GeoArticle article, boolean includeVideo) {
      long generation = this.requests.generation();
      try {
      return CompletableFuture.supplyAsync(() -> {
         if (!this.requests.isCurrent(generation)) return GeoMediaSet.EMPTY;
         try {
            List<GeoPhoto> photos = new ArrayList<>();
            GeoPhoto articleLead = this.articleLeadPhotoWithFallback(language, article, generation);
            if (articleLead != null) photos.add(articleLead);
            photos.addAll(this.nearbyPhotos(latitude, longitude, language, article, generation));
            photos = deduplicatePhotos(photos);
            List<GeoVideo> videos = includeVideo ? this.entityVideos(latitude, longitude, language, article, generation) : List.of();
            return new GeoMediaSet(photos, videos);
         } catch (Exception error) {
            TellusMinimap.LOGGER.debug("Wikimedia media lookup failed: {}", error.getMessage());
            return GeoMediaSet.EMPTY;
         }
      }, this.executor);
      } catch (RejectedExecutionException rejected) {
         TellusMinimap.LOGGER.debug("{} media queue is full; skipping this request", this.getClass().getSimpleName());
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
   }

   /**
    * Prefer the lead image of the actual encyclopedia entity before generic nearby photos.
    *
    * <p>This matters for administrative areas such as mainland-China counties: a geosearch around
    * the clicked point can return an unrelated landmark, while the county's Wikipedia lead image is
    * explicitly attached to that entity. Image bytes are still loaded asynchronously by the shared
    * media pipeline; this lookup only discovers metadata and a thumbnail URL.</p>
    */
   private GeoPhoto articleLeadPhotoWithFallback(String language, GeoArticle article, long generation) {
      if (article == null || article.title().isBlank()) return null;
      String primary = wikiLanguage(language);
      for (String title : GeoTitleAliases.lookupVariants(article.title())) {
         GeoPhoto photo = this.articleLeadPhotoForLanguage(primary, title, article, generation);
         if (photo != null) return photo;
      }
      if (!"en".equals(primary)) {
         for (String title : GeoTitleAliases.lookupVariants(article.title())) {
            GeoPhoto photo = this.articleLeadPhotoForLanguage("en", title, article, generation);
            if (photo != null) return photo;
         }
      }
      return null;
   }

   private GeoPhoto articleLeadPhotoForLanguage(String language, String requestedTitle, GeoArticle article, long generation) {
      try {
         String host = language + ".wikipedia.org";
         JsonObject root = readJson("https://" + host + "/w/api.php?" + query(
            "action", "query", "format", "json", "formatversion", "2", "redirects", "1",
            "titles", requestedTitle, "prop", "pageimages|info", "piprop", "thumbnail|name",
            "pithumbsize", "960", "inprop", "url"
         ), generation);
         JsonObject queryRoot = object(root, "query");
         JsonArray pages = queryRoot == null ? null : array(queryRoot, "pages");
         if (pages == null || pages.isEmpty() || !pages.get(0).isJsonObject()) return null;
         JsonObject page = pages.get(0).getAsJsonObject();
         if (page.has("missing")) return null;
         String imageName = string(page, "pageimage");
         if (imageName.isBlank() || reject(imageName)) return null;
         return this.commonsLeadPhoto(imageName, article, generation);
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Wikipedia lead-image lookup failed for '{}': {}", requestedTitle, error.getMessage());
         return null;
      }
   }

   private GeoPhoto commonsLeadPhoto(String imageName, GeoArticle article, long generation) throws IOException {
      String fileTitle = imageName.regionMatches(true, 0, "File:", 0, 5) ? imageName : "File:" + imageName;
      JsonObject root = readJson("https://commons.wikimedia.org/w/api.php?" + query(
         "action", "query", "format", "json", "formatversion", "2", "titles", fileTitle,
         "prop", "imageinfo", "iiprop", "url|mime|mediatype|size|extmetadata", "iiurlwidth", "960",
         "iiextmetadatafilter", "Artist|LicenseShortName|ImageDescription|ObjectName"
      ), generation);
      JsonObject queryRoot = object(root, "query");
      JsonArray pages = queryRoot == null ? null : array(queryRoot, "pages");
      if (pages == null || pages.isEmpty() || !pages.get(0).isJsonObject()) return null;
      JsonObject page = pages.get(0).getAsJsonObject();
      if (page.has("missing")) return null;
      JsonArray infos = array(page, "imageinfo");
      if (infos == null || infos.isEmpty() || !infos.get(0).isJsonObject()) return null;
      JsonObject info = infos.get(0).getAsJsonObject();
      String mediaType = string(info, "mediatype").toUpperCase(Locale.ROOT);
      String mime = string(info, "mime").toLowerCase(Locale.ROOT);
      if (!(mediaType.contains("BITMAP") || mime.startsWith("image/")) || mime.contains("svg") || mime.contains("gif")) return null;
      String url = firstNonBlank(string(info, "thumburl"), string(info, "url"));
      if (url.isBlank()) return null;
      JsonObject metadata = object(info, "extmetadata");
      String caption = meta(metadata, "ImageDescription");
      if (caption.isBlank()) caption = meta(metadata, "ObjectName");
      if (reject(caption)) return null;
      String author = meta(metadata, "Artist");
      String license = meta(metadata, "LicenseShortName");
      double distance = Double.isFinite(article.matchDistanceMeters()) ? article.matchDistanceMeters() : 0.0;
      return new GeoPhoto(
         "commons:" + integer(page, "pageid", fileTitle.hashCode()),
         caption.isBlank() ? cleanFileTitle(fileTitle) : caption,
         author, license, "Wikimedia Commons", pageUrl(fileTitle),
         article.latitude(), article.longitude(), distance, 0.95, List.of(url)
      );
   }

   private static List<GeoPhoto> deduplicatePhotos(List<GeoPhoto> photos) {
      if (photos == null || photos.isEmpty()) return List.of();
      java.util.LinkedHashMap<String, GeoPhoto> unique = new java.util.LinkedHashMap<>();
      for (GeoPhoto photo : photos) {
         if (photo == null || !photo.available()) continue;
         String key = !photo.id().isBlank() ? photo.id().toLowerCase(Locale.ROOT)
            : photo.urls().get(0).toLowerCase(Locale.ROOT);
         GeoPhoto existing = unique.get(key);
         if (existing == null || photo.confidence() > existing.confidence()) unique.put(key, photo);
      }
      List<GeoPhoto> out = new ArrayList<>(unique.values());
      out.sort(Comparator.comparingDouble(GeoPhoto::confidence).reversed().thenComparingDouble(GeoPhoto::distanceMeters));
      return out.size() > 6 ? List.copyOf(out.subList(0, 6)) : List.copyOf(out);
   }

   private List<GeoPhoto> nearbyPhotos(double lat, double lon, String language, GeoArticle article, long generation) throws IOException {
      String api = "https://commons.wikimedia.org/w/api.php?" + query(
         "action", "query", "format", "json", "formatversion", "2",
         "generator", "geosearch", "ggsnamespace", "6", "ggslimit", "12", "ggsradius", "10000",
         "ggscoord", String.format(Locale.ROOT, "%.6f|%.6f", lat, lon),
         "prop", "imageinfo|coordinates",
         "iiprop", "url|mime|mediatype|size|extmetadata", "iiurlwidth", "960",
         "iiextmetadatalanguage", wikiLanguage(language),
         "iiextmetadatafilter", "Artist|LicenseShortName|ImageDescription|ObjectName|Categories"
      );
      JsonObject root = readJson(api, generation);
      JsonArray pages = object(root, "query") == null ? null : array(object(root, "query"), "pages");
      if (pages == null) return List.of();
      List<GeoPhoto> out = new ArrayList<>();
      String articleTitle = article == null ? "" : article.title();
      for (JsonElement element : pages) {
         if (!element.isJsonObject()) continue;
         JsonObject page = element.getAsJsonObject();
         String title = string(page, "title");
         if (reject(title)) continue;
         JsonArray infos = array(page, "imageinfo");
         if (infos == null || infos.isEmpty() || !infos.get(0).isJsonObject()) continue;
         JsonObject info = infos.get(0).getAsJsonObject();
         String mediaType = string(info, "mediatype").toUpperCase(Locale.ROOT);
         String mime = string(info, "mime").toLowerCase(Locale.ROOT);
         if (!(mediaType.contains("BITMAP") || mime.startsWith("image/"))) continue;
         if (mime.contains("svg") || mime.contains("gif")) continue;
         String url = firstNonBlank(string(info, "thumburl"), string(info, "url"));
         if (url.isBlank()) continue;
         int width = integer(info, "thumbwidth", integer(info, "width", 0));
         int height = integer(info, "thumbheight", integer(info, "height", 0));
         if (width > 0 && height > 0 && (width < 240 || height < 160)) continue;

         double photoLat = Double.NaN, photoLon = Double.NaN;
         JsonArray coords = array(page, "coordinates");
         if (coords != null && !coords.isEmpty() && coords.get(0).isJsonObject()) {
            JsonObject c = coords.get(0).getAsJsonObject();
            photoLat = number(c, "lat", Double.NaN); photoLon = number(c, "lon", Double.NaN);
         }
         double distance = Double.isFinite(photoLat) && Double.isFinite(photoLon)
            ? haversine(lat, lon, photoLat, photoLon) : Double.POSITIVE_INFINITY;
         JsonObject meta = object(info, "extmetadata");
         String caption = meta(meta, "ImageDescription");
         if (caption.isBlank()) caption = meta(meta, "ObjectName");
         if (reject(caption)) continue;
         String author = meta(meta, "Artist");
         String license = meta(meta, "LicenseShortName");
         double confidence = score(distance, title, caption, articleTitle, width, height);
         if (confidence < 0.48) continue;
         out.add(new GeoPhoto(
            "commons:" + integer(page, "pageid", title.hashCode()), cleanFileTitle(title), author, license,
            "Wikimedia Commons", pageUrl(title), photoLat, photoLon, distance, confidence, List.of(url)
         ));
      }
      out.sort(Comparator.comparingDouble(GeoPhoto::confidence).reversed().thenComparingDouble(GeoPhoto::distanceMeters));
      return out.size() > 6 ? List.copyOf(out.subList(0, 6)) : List.copyOf(out);
   }

   private List<GeoVideo> entityVideos(double lat, double lon, String language, GeoArticle article, long generation) {
      try {
         String qid = wikidataItem(lat, lon, language, article, generation);
         if (qid.isBlank()) return List.of();
         JsonObject entityRoot = readJson("https://www.wikidata.org/w/api.php?" + query(
            "action", "wbgetentities", "format", "json", "ids", qid, "props", "claims|labels", "languages", wikiLanguage(language) + "|en"
         ), generation);
         JsonObject entity = object(object(entityRoot, "entities"), qid);
         JsonObject claims = object(entity, "claims");
         JsonArray p10 = claims == null ? null : array(claims, "P10");
         if (p10 == null) return List.of();
         List<String> files = new ArrayList<>();
         for (JsonElement claimElement : p10) {
            if (!claimElement.isJsonObject()) continue;
            JsonObject claim = claimElement.getAsJsonObject();
            JsonObject mainsnak = object(claim, "mainsnak");
            JsonObject datavalue = object(mainsnak, "datavalue");
            String file = string(datavalue, "value");
            if (!file.isBlank()) files.add(file);
            if (files.size() >= 3) break;
         }
         List<GeoVideo> videos = new ArrayList<>();
         for (String file : files) {
            GeoVideo video = videoInfo(file, language, generation);
            if (video != null) videos.add(video);
         }
         return videos;
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Wikidata video discovery failed: {}", error.getMessage());
         return List.of();
      }
   }

   private String wikidataItem(double lat, double lon, String language, GeoArticle article, long generation) throws IOException {
      String host = wikiLanguage(language) + ".wikipedia.org";
      String title = article != null && "Wikipedia".equalsIgnoreCase(article.sourceName()) ? article.title() : "";
      String url;
      if (!title.isBlank()) {
         url = "https://" + host + "/w/api.php?" + query("action", "query", "format", "json", "formatversion", "2",
            "titles", title, "prop", "pageprops", "ppprop", "wikibase_item");
      } else {
         url = "https://" + host + "/w/api.php?" + query("action", "query", "format", "json", "formatversion", "2",
            "generator", "geosearch", "ggsnamespace", "0", "ggslimit", "1", "ggsradius", "10000",
            "ggscoord", String.format(Locale.ROOT, "%.6f|%.6f", lat, lon), "prop", "pageprops", "ppprop", "wikibase_item");
      }
      JsonObject root = readJson(url, generation);
      JsonObject query = object(root, "query"); JsonArray pages = query == null ? null : array(query, "pages");
      if (pages == null || pages.isEmpty() || !pages.get(0).isJsonObject()) return "";
      return string(object(pages.get(0).getAsJsonObject(), "pageprops"), "wikibase_item");
   }

   private GeoVideo videoInfo(String filename, String language, long generation) throws IOException {
      String title = filename.regionMatches(true, 0, "File:", 0, 5) ? filename : "File:" + filename;
      JsonObject root = readJson("https://commons.wikimedia.org/w/api.php?" + query(
         "action", "query", "format", "json", "formatversion", "2", "titles", title,
         "prop", "videoinfo", "viprop", "url|derivatives|timedtext|extmetadata|size", "viurlwidth", "640"
      ), generation);
      JsonObject queryRoot = object(root, "query"); JsonArray pages = queryRoot == null ? null : array(queryRoot, "pages");
      if (pages == null || pages.isEmpty() || !pages.get(0).isJsonObject()) return null;
      JsonObject page = pages.get(0).getAsJsonObject(); JsonArray infos = array(page, "videoinfo");
      if (infos == null || infos.isEmpty() || !infos.get(0).isJsonObject()) return null;
      JsonObject info = infos.get(0).getAsJsonObject();
      String stream = selectDerivative(array(info, "derivatives"));
      if (stream.isBlank()) stream = string(info, "url");
      if (stream.isBlank()) return null;
      String thumb = string(info, "thumburl");
      List<String> thumbs = thumb.isBlank() ? List.of() : MediaUrlResolver.candidates(thumb);
      List<GeoVideo.SubtitleTrack> tracks = parseTimedText(array(info, "timedtext"));
      long duration = Math.round(number(info, "duration", 0.0) * 1000.0);
      return new GeoVideo(
         "commons-video:" + integer(page, "pageid", title.hashCode()), cleanFileTitle(title), "Wikimedia Commons",
         pageUrl(title), stream, "", duration, thumbs, tracks
      );
   }

   private static String selectDerivative(JsonArray derivatives) {
      if (derivatives == null) return "";
      String best = ""; int bestScore = Integer.MIN_VALUE;
      for (JsonElement element : derivatives) {
         if (!element.isJsonObject()) continue;
         JsonObject d = element.getAsJsonObject(); String src = firstNonBlank(string(d, "src"), string(d, "url"));
         if (src.isBlank()) continue;
         String type = string(d, "type").toLowerCase(Locale.ROOT);
         int width = integer(d, "width", 0);
         int score = (type.contains("webm") ? 80 : type.contains("mp4") ? 75 : 20) + Math.min(720, Math.max(0, width)) / 20;
         if (width > 1280) score -= 60;
         if (score > bestScore) { bestScore = score; best = src; }
      }
      return best;
   }

   private static List<GeoVideo.SubtitleTrack> parseTimedText(JsonArray array) {
      if (array == null) return List.of();
      List<GeoVideo.SubtitleTrack> out = new ArrayList<>();
      Set<String> seen = new HashSet<>();
      for (JsonElement element : array) {
         if (!element.isJsonObject()) continue;
         JsonObject t = element.getAsJsonObject();
         String lang = firstNonBlank(string(t, "lang"), string(t, "language"));
         String url = firstNonBlank(string(t, "src"), string(t, "url"));
         if (url.isBlank() || !seen.add(lang + "|" + url)) continue;
         out.add(new GeoVideo.SubtitleTrack(lang, firstNonBlank(string(t, "title"), lang), url, false));
      }
      return out;
   }

   private JsonObject readJson(String url, long generation) throws IOException {
      DataHttpTransport.Response response = DataHttpTransport.get(
         URI.create(url), this.requests, generation, 3000, 6500, MAX_JSON,
         "TellusMinimap/0.0.1 (Minecraft geographic media; contact via project)", Map.of("Accept", "application/json")
      );
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      JsonElement parsed = JsonParser.parseString(response.utf8());
      return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
   }

   private static double score(double distance, String title, String caption, String articleTitle, int width, int height) {
      double score = Double.isFinite(distance) ? 0.62 + 0.20 * (1.0 - Math.min(1.0, distance / 10000.0)) : 0.55;
      String haystack = normalize(title + " " + caption), target = normalize(articleTitle);
      if (!target.isBlank() && haystack.contains(target)) score += 0.14;
      if (width > 0 && height > 0 && width >= height) score += 0.04;
      return Math.max(0.0, Math.min(0.97, score));
   }
   private static boolean reject(String value) {
      String text = Objects.toString(value, "").toLowerCase(Locale.ROOT);
      for (String word : REJECT_WORDS) if (text.contains(word)) return true;
      return false;
   }
   private static String normalize(String value) { return Objects.toString(value, "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", ""); }
   private static String cleanFileTitle(String title) { return title == null ? "" : title.replaceFirst("(?i)^File:", "").replace('_', ' '); }
   private static String pageUrl(String title) { return "https://commons.wikimedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8).replace("+", "%20"); }
   private static String wikiLanguage(String language) {
      String v = Objects.toString(language, "en").toLowerCase(Locale.ROOT).replace('_', '-');
      String base = v.split("-", 2)[0]; return base.matches("[a-z]{2,3}") ? base : "en";
   }
   private static String query(String... entries) {
      StringBuilder out = new StringBuilder();
      for (int i=0;i+1<entries.length;i+=2) { if (out.length()>0) out.append('&'); out.append(URLEncoder.encode(entries[i], StandardCharsets.UTF_8)).append('=').append(URLEncoder.encode(entries[i+1], StandardCharsets.UTF_8)); }
      return out.toString();
   }
   private static JsonObject object(JsonObject root, String key) {
      if (root == null) return null; JsonElement v = root.get(key); return v != null && v.isJsonObject() ? v.getAsJsonObject() : null;
   }
   private static JsonArray array(JsonObject root, String key) {
      if (root == null) return null; JsonElement v = root.get(key); return v != null && v.isJsonArray() ? v.getAsJsonArray() : null;
   }
   private static String string(JsonObject root, String key) {
      try { JsonElement v = root == null ? null : root.get(key); return v != null && v.isJsonPrimitive() ? v.getAsString().trim() : ""; } catch (RuntimeException ignored) { return ""; }
   }
   private static double number(JsonObject root, String key, double fallback) {
      try { JsonElement v = root == null ? null : root.get(key); return v != null && v.isJsonPrimitive() ? v.getAsDouble() : fallback; } catch (RuntimeException ignored) { return fallback; }
   }
   private static int integer(JsonObject root, String key, int fallback) { try { return (int)Math.round(number(root,key,fallback)); } catch (RuntimeException ignored) { return fallback; } }
   private static String meta(JsonObject root, String key) { JsonObject v = object(root,key); return stripHtml(string(v,"value")); }
   private static String stripHtml(String value) { return Objects.toString(value, "").replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim(); }
   private static String firstNonBlank(String... values) { if (values != null) for (String v : values) if (v != null && !v.isBlank()) return v; return ""; }
   private static double haversine(double lat1,double lon1,double lat2,double lon2) {
      double p1=Math.toRadians(lat1),p2=Math.toRadians(lat2),dp=Math.toRadians(lat2-lat1),dl=Math.toRadians(lon2-lon1);
      double h=Math.sin(dp/2)*Math.sin(dp/2)+Math.cos(p1)*Math.cos(p2)*Math.sin(dl/2)*Math.sin(dl/2);
      return EARTH_RADIUS*2*Math.atan2(Math.sqrt(h),Math.sqrt(Math.max(0,1-h)));
   }
   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }
}
