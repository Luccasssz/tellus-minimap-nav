package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.client.Minecraft;

/** Lazy full-article sections. Never requested by the marker card or HUD. */
public final class GeoKnowledgeExpansionService {
   private static final GeoKnowledgeExpansionService INSTANCE = new GeoKnowledgeExpansionService();
   private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
   private final Object lock = new Object();
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private final DataAsyncScheduler.SerialExecutor executor = DataAsyncScheduler.serialBackground("knowledge-expansion");
   private final LinkedHashMap<String, CompletableFuture<GeoKnowledgeExpansion>> cache = new LinkedHashMap<>(16, .75F, true);

   public static GeoKnowledgeExpansionService get() { return INSTANCE; }
   private GeoKnowledgeExpansionService() {}

   public CompletableFuture<GeoKnowledgeExpansion> lookup(GeoArticle article, double lat, double lon) {
      String lang = languageCode();
      String key = lang + ":" + Math.round(lat * 1000.0) + ":" + Math.round(lon * 1000.0) + ":" + (article == null ? "" : article.id());
      CompletableFuture<GeoKnowledgeExpansion> shared;
      synchronized (this.lock) {
         shared = this.cache.get(key);
         if (shared == null) {
            long generation = this.requests.generation();
            try { shared = CompletableFuture.supplyAsync(() -> this.load(article, lat, lon, lang, generation), this.executor); }
            catch (RejectedExecutionException busy) { return CompletableFuture.completedFuture(GeoKnowledgeExpansion.EMPTY); }
            this.cache.put(key, shared);
            while (this.cache.size() > 64) {
               var iterator = this.cache.entrySet().iterator();
               if (!iterator.hasNext()) break;
               iterator.next();
               iterator.remove();
            }
            CompletableFuture<GeoKnowledgeExpansion> canonical = shared;
            canonical.whenComplete((value, error) -> {
               if (error != null || value == null || value.sections().isEmpty())
                  synchronized (this.lock) { this.cache.remove(key, canonical); }
            });
         }
      }
      CompletableFuture<GeoKnowledgeExpansion> detached = new CompletableFuture<>();
      shared.whenComplete((value, error) -> detached.complete(error == null && value != null ? value : GeoKnowledgeExpansion.EMPTY));
      return detached;
   }


   public void invalidate(double latitude, double longitude) {
      String needle = ":" + Math.round(latitude * 1000.0) + ":" + Math.round(longitude * 1000.0) + ":";
      synchronized (this.lock) { this.cache.entrySet().removeIf(entry -> entry.getKey().contains(needle)); }
   }

   public void clearSession() {
      List<CompletableFuture<GeoKnowledgeExpansion>> futures;
      synchronized (this.lock) {
         futures = new ArrayList<>(this.cache.values());
         this.cache.clear();
      }
      this.requests.cancel();
      for (CompletableFuture<GeoKnowledgeExpansion> future : futures) if (future != null && !future.isDone()) future.cancel(true);
   }

   private GeoKnowledgeExpansion load(GeoArticle article, double lat, double lon, String lang, long generation) {
      if (!this.requests.isCurrent(generation)) return GeoKnowledgeExpansion.EMPTY;
      if (isBaiduArticle(article) && ClientConfig.allowPublicKnowledgeWebFallback() && ClientConfig.knowledgeWebSourceEnabled("baidu")) {
         try {
            BaiduBaikeWebClient.Page page = BaiduBaikeWebClient.fetch(article.title(), this.requests, generation);
            if (!page.sections().isEmpty()) return new GeoKnowledgeExpansion(page.sections());
         } catch (Exception error) {
            TellusMinimap.LOGGER.debug("Direct Baidu Baike full article unavailable: {}", error.getMessage());
         }
      }

      if (!this.requests.isCurrent(generation)) return GeoKnowledgeExpansion.EMPTY;
      if (ClientConfig.allowPublicKnowledgeWebFallback() && ClientConfig.knowledgeWebSourceEnabled("atlas")) for (String base : gatewayEndpoints()) {
         if (!this.requests.isCurrent(generation)) return GeoKnowledgeExpansion.EMPTY;
         try {
            String url = base + "/knowledge/full?lat=" + enc(String.format(Locale.ROOT, "%.6f", lat))
               + "&lon=" + enc(String.format(Locale.ROOT, "%.6f", lon)) + "&lang=" + enc(lang);
            if (article != null && !article.id().isBlank()) url += "&id=" + enc(article.id());
            JsonObject root = this.getJson(url, generation);
            GeoKnowledgeExpansion parsed = parseExpansion(root);
            if (!parsed.sections().isEmpty()) return parsed;
         } catch (Exception error) {
            TellusMinimap.LOGGER.debug("Full geographic knowledge unavailable from {}: {}", base, error.getMessage());
         }
      }

      if (isWikipediaArticle(article) && ClientConfig.knowledgeWebSourceEnabled("mediawiki")) {
         try {
            GeoKnowledgeExpansion direct = this.loadWikipediaFull(article, lang, generation);
            if (!direct.sections().isEmpty()) return direct;
         } catch (Exception error) {
            TellusMinimap.LOGGER.debug("Direct Wikipedia full article unavailable: {}", error.getMessage());
         }
      }
      return GeoKnowledgeExpansion.EMPTY;
   }

   private GeoKnowledgeExpansion loadWikipediaFull(GeoArticle article, String language, long generation) throws IOException {
      String lang = normalizeWikiLanguage(language);
      String params = "action=query&format=json&formatversion=2&prop=extracts%7Cinfo"
         + "&explaintext=1&exsectionformat=wiki&inprop=url&redirects=1&titles=" + enc(article.title());
      JsonObject root = this.getJson(wikiApiUri(lang, params).toString(), generation);
      JsonObject query = root.has("query") && root.get("query").isJsonObject() ? root.getAsJsonObject("query") : null;
      JsonArray pages = query != null && query.has("pages") && query.get("pages").isJsonArray() ? query.getAsJsonArray("pages") : null;
      if (pages == null || pages.isEmpty() || !pages.get(0).isJsonObject()) return GeoKnowledgeExpansion.EMPTY;
      JsonObject page = pages.get(0).getAsJsonObject();
      String extract = str(page, "extract");
      if (extract.isBlank()) return GeoKnowledgeExpansion.EMPTY;
      if (extract.length() > 24000) extract = extract.substring(0, 24000).trim();
      String sourceUrl = str(page, "fullurl");
      if (sourceUrl.isBlank()) sourceUrl = article.sourceUrl();
      return new GeoKnowledgeExpansion(splitWikipediaSections(extract, sourceUrl, lang));
   }

   private static List<GeoSection> splitWikipediaSections(String extract, String sourceUrl, String lang) {
      List<GeoSection> sections = new ArrayList<>();
      String heading = "百科正文";
      StringBuilder body = new StringBuilder();
      for (String rawLine : extract.replace("\r", "").split("\n")) {
         String line = rawLine.trim();
         if (line.matches("^={2,6}\\s*.+?\\s*={2,6}$")) {
            appendWikipediaSection(sections, heading, body.toString(), sourceUrl, lang);
            heading = line.replaceFirst("^={2,6}\\s*", "").replaceFirst("\\s*={2,6}$", "").trim();
            body.setLength(0);
         } else {
            if (!line.isBlank() && body.length() > 0) body.append('\n');
            if (!line.isBlank()) body.append(line);
         }
      }
      appendWikipediaSection(sections, heading, body.toString(), sourceUrl, lang);
      return List.copyOf(sections);
   }

   private static void appendWikipediaSection(List<GeoSection> sections, String heading, String text, String sourceUrl, String lang) {
      String clean = text == null ? "" : text.trim();
      if (clean.isBlank() || sections.size() >= 12) return;
      if (clean.length() > 5000) clean = clean.substring(0, 5000).trim() + "…";
      sections.add(new GeoSection(heading == null || heading.isBlank() ? "百科正文" : heading, clean, "Wikipedia", sourceUrl, lang, "", false));
   }

   private static boolean isBaiduArticle(GeoArticle article) {
      if (article == null) return false;
      String id = article.id().toLowerCase(Locale.ROOT);
      return id.startsWith("baidu:") || id.startsWith("baidu-web:") || "百度百科".equals(article.sourceName());
   }

   private static boolean isWikipediaArticle(GeoArticle article) {
      if (article == null) return false;
      return article.id().toLowerCase(Locale.ROOT).startsWith("wikipedia:") || "Wikipedia".equalsIgnoreCase(article.sourceName());
   }


   private static URI wikiApiBase(String language) {
      String lang = normalizeWikiLanguage(language);
      String configured = ClientConfig.configuredWikimediaApiBase();
      String raw = configured == null || configured.isBlank() ? "https://{lang}.wikipedia.org" : configured.trim();
      raw = raw.replace("{lang}", lang);
      try {
         URI base = URI.create(raw);
         if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost() == null || base.getHost().isBlank())
            throw new IllegalArgumentException("MediaWiki API base must be https");
         String path = base.getPath() == null ? "" : base.getPath();
         if (path.isBlank() || "/".equals(path)) path = "/w/api.php";
         else if (!path.endsWith("api.php")) path = path.endsWith("/") ? path + "api.php" : path + "/api.php";
         return new URI(base.getScheme(), base.getUserInfo(), base.getHost(), base.getPort(), path, null, null);
      } catch (Exception invalid) {
         return URI.create("https://" + lang + ".wikipedia.org/w/api.php");
      }
   }

   private static URI wikiApiUri(String language, String params) {
      return URI.create(wikiApiBase(language).toString() + "?" + params);
   }

   private static String normalizeWikiLanguage(String language) {
      if (language == null || language.isBlank()) return "en";
      String value = language.toLowerCase(Locale.ROOT).replace('-', '_');
      String base = value.contains("_") ? value.substring(0, value.indexOf('_')) : value;
      return base.matches("[a-z]{2,3}") ? base : "en";
   }

   private static GeoKnowledgeExpansion parseExpansion(JsonObject root) {
      JsonArray array = root.has("sections") && root.get("sections").isJsonArray() ? root.getAsJsonArray("sections") : new JsonArray();
      List<GeoSection> sections = new ArrayList<>();
      int chars = 0;
      for (JsonElement element : array) {
         if (!element.isJsonObject()) continue;
         JsonObject o = element.getAsJsonObject();
         String text = str(o, "text");
         if (text.isBlank()) continue;
         if (text.length() > 5000) text = text.substring(0, 5000).trim() + "…";
         chars += text.length();
         if (chars > 24000) break;
         sections.add(new GeoSection(
            str(o, "title"), text, str(o, "source_name"), str(o, "source_url"),
            str(o, "source_language"), str(o, "license"), bool(o, "translated")
         ));
         if (sections.size() >= 12) break;
      }
      return new GeoKnowledgeExpansion(sections);
   }

   private JsonObject getJson(String url, long generation) throws IOException {
      URI uri = URI.create(url);
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, this.requests, generation, 4000, 9000, MAX_RESPONSE_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; lazy full knowledge)", AtlasGatewayAuth.headers(uri, Map.of("Accept", "application/json"))
      );
      if (response.status() == 404) return new JsonObject();
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      JsonElement parsed = JsonParser.parseString(response.utf8());
      if (!parsed.isJsonObject()) throw new IOException("invalid full knowledge JSON");
      return parsed.getAsJsonObject();
   }

   private static List<String> gatewayEndpoints() {
      LinkedHashSet<String> endpoints = new LinkedHashSet<>();
      String regional = trimSlash(ClientConfig.configuredAtlasRegionalEndpoint());
      String global = trimSlash(ClientConfig.configuredAtlasGlobalEndpoint());
      if (!regional.isBlank()) endpoints.add(regional);
      if (!global.isBlank()) endpoints.add(global);
      return List.copyOf(endpoints);
   }
   private static String languageCode() {
      try { String v = Minecraft.getInstance().getLanguageManager().getSelected(); if (v != null && !v.isBlank()) return v.toLowerCase(Locale.ROOT); }
      catch (RuntimeException ignored) {}
      return Locale.getDefault().toLanguageTag().replace('-', '_').toLowerCase(Locale.ROOT);
   }
   private static String str(JsonObject o, String k) { try { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString().trim() : ""; } catch (RuntimeException ignored) { return ""; } }
   private static boolean bool(JsonObject o, String k) { try { return o.has(k) && o.get(k).getAsBoolean(); } catch (RuntimeException ignored) { return false; } }
   private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
   private static String trimSlash(String value) { String v = value == null ? "" : value.trim(); while (v.endsWith("/")) v = v.substring(0, v.length() - 1); return v; }
}
