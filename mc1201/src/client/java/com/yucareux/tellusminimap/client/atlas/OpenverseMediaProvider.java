package com.yucareux.tellusminimap.client.atlas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.geo.CanonicalPlace;
import com.yucareux.tellusminimap.client.geo.PlaceAliasResolver;
import com.yucareux.tellusminimap.client.geo.PlaceIdentityStore;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/** Broad open-web fallback through Openverse; only explicitly reusable photo licenses are requested. */
final class OpenverseMediaProvider implements GeoMediaProvider {
   private static final int MAX_JSON = 2 * 1024 * 1024;
   private static final Set<String> ALLOWED_LICENSES = Set.of("cc0", "pdm", "by", "by-sa");
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor = DataAsyncScheduler.serialInteractive("openverse-media");

   @Override
   public CompletableFuture<GeoMediaSet> find(double latitude, double longitude, String language, GeoArticle article, boolean includeVideo) {
      if (includeVideo) return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      long token = this.requests.generation();
      return GeoContextService.get().resolve(latitude, longitude).thenCompose(context -> {
         String precise = context == null ? "" : context.preciseLocality();
         String articleTitle = article == null ? "" : article.title();
         // The encyclopedia article is scoped to the user's selected admin level. Searching a
         // neighbourhood first can starve county/town pages of useful imagery, so preserve the
         // selected entity as the primary web-photo query and use locality only as a fallback.
         String query = !articleTitle.isBlank() ? articleTitle : precise;
         if (query.isBlank()) return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
         PlaceIdentityStore.CanonicalMatch shared = PlaceIdentityStore.get().canonicalNearest(latitude, longitude, language, 5.0);
         List<String> aliases = shared == null || shared.place() == null ? List.of()
            : PlaceAliasResolver.queries(shared.place(), PlaceAliasResolver.Target.OPEN_MEDIA, language);
         try {
            return CompletableFuture.supplyAsync(() -> this.query(query, articleTitle, aliases, latitude, longitude, token), this.executor);
         } catch (RejectedExecutionException busy) {
            return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
         }
      });
   }

   private GeoMediaSet query(String place, String articleTitle, List<String> aliases, double latitude, double longitude, long token) {
      if (!this.requests.isCurrent(token)) return GeoMediaSet.EMPTY;
      try {
         String q = URLEncoder.encode(place, StandardCharsets.UTF_8);
         String url = "https://api.openverse.org/v1/images/?page_size=16&license=cc0,pdm,by,by-sa&q=" + q;
         JsonObject root = readJson(url, token);
         JsonArray results = array(root, "results");
         if (results == null) return GeoMediaSet.EMPTY;
         List<GeoPhoto> photos = new ArrayList<>();
         String normalizedPlace = normalize(place);
         String normalizedArticle = normalize(articleTitle);
         List<String> normalizedAliases = aliases == null ? List.of() : aliases.stream()
            .map(OpenverseMediaProvider::normalize).filter(value -> !value.isBlank()).distinct().toList();
         for (JsonElement element : results) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String title = string(item, "title");
            String license = string(item, "license").toLowerCase(Locale.ROOT);
            if (!ALLOWED_LICENSES.contains(license) || GeoPhotoQuality.rejectText(title)) continue;
            int width = integer(item, "width");
            int height = integer(item, "height");
            if (width > 0 && height > 0 && (width < 320 || height < 180)) continue;
            String metadata = normalize(title + " " + tags(item));
            boolean exact = !normalizedPlace.isBlank() && metadata.contains(normalizedPlace);
            boolean aliasMatch = normalizedAliases.stream().anyMatch(metadata::contains);
            boolean parent = !normalizedArticle.isBlank() && metadata.contains(normalizedArticle);
            // TM52.2 broadens identity evidence from one literal title to the CanonicalPlace alias
            // set, but still fails closed when the media metadata names neither the place nor a
            // verified parent/article title. Generic pretty pictures are never accepted blindly.
            if (!exact && !aliasMatch && !parent) continue;
            String thumbnail = string(item, "thumbnail");
            String original = string(item, "url");
            if (thumbnail.isBlank() && original.isBlank()) continue;
            List<String> urls = thumbnail.isBlank() ? List.of(original)
               : original.isBlank() || original.equals(thumbnail) ? List.of(thumbnail) : List.of(thumbnail, original);
            String source = firstNonBlank(string(item, "source"), string(item, "provider"), "Openverse");
            String sourceUrl = firstNonBlank(string(item, "foreign_landing_url"), string(item, "detail_url"));
            String creator = string(item, "creator");
            double confidence = exact || aliasMatch ? 0.84 : 0.68;
            GeoPhoto photo = new GeoPhoto(
               "openverse:" + string(item, "id"), title, creator, licenseLabel(license, string(item, "license_version")),
               "Openverse / " + source, sourceUrl, latitude, longitude, Double.POSITIVE_INFINITY, confidence, urls
            );
            if (GeoPhotoQuality.usable(photo)) photos.add(photo);
            if (photos.size() >= 6) break;
         }
         return new GeoMediaSet(photos, List.of());
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Openverse photo fallback unavailable: {}", error.getMessage());
         return GeoMediaSet.EMPTY;
      }
   }

   private JsonObject readJson(String url, long token) throws IOException {
      DataHttpTransport.Response response = DataHttpTransport.get(
         URI.create(url), this.requests, token, 3500, 7500, MAX_JSON,
         "TellusMinimap/0.0.1 (Minecraft Mod; open licensed geographic photography)", Map.of("Accept", "application/json")
      );
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      JsonElement parsed = JsonParser.parseString(response.utf8());
      return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
   }

   private static String tags(JsonObject item) {
      JsonArray tags = array(item, "tags");
      if (tags == null) return "";
      StringBuilder out = new StringBuilder();
      for (JsonElement element : tags) {
         if (!element.isJsonObject()) continue;
         String name = string(element.getAsJsonObject(), "name");
         if (!name.isBlank()) out.append(' ').append(name);
      }
      return out.toString();
   }

   private static String normalize(String value) {
      return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[\\s/·,，.。()（）\\-—–_]", "");
   }
   private static String licenseLabel(String license, String version) {
      String base = license.toUpperCase(Locale.ROOT).replace("PDM", "Public Domain Mark");
      return version == null || version.isBlank() ? base : base + " " + version;
   }
   private static String firstNonBlank(String... values) { for (String v : values) if (v != null && !v.isBlank()) return v; return ""; }
   private static JsonArray array(JsonObject root, String key) { JsonElement v = root == null ? null : root.get(key); return v != null && v.isJsonArray() ? v.getAsJsonArray() : null; }
   private static String string(JsonObject root, String key) { try { JsonElement v = root.get(key); return v != null && v.isJsonPrimitive() ? v.getAsString().trim() : ""; } catch (RuntimeException ignored) { return ""; } }
   private static int integer(JsonObject root, String key) { try { JsonElement v = root.get(key); return v != null && v.isJsonPrimitive() ? v.getAsInt() : 0; } catch (RuntimeException ignored) { return 0; } }

   @Override
   public void cancelActiveRequests() {
      this.requests.cancel();
   }
}
