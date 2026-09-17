package com.yucareux.tellusminimap.client.atlas;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persistent stale-while-revalidate cache for encyclopedia articles that actually succeeded online.
 *
 * <p>This is not a bundled encyclopedia and never manufactures content while offline. It only keeps
 * a bounded copy of rich articles the player has already received, so reopening the same place does
 * not flash empty content while Wikimedia/Baidu/a gateway is reconnecting. Every cache hit is still
 * paired with a normal online refresh by {@link GeoKnowledgeService}.</p>
 */
final class PersistentKnowledgeCache {
   static final PersistentKnowledgeCache INSTANCE = new PersistentKnowledgeCache();

   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
   private static final int MAX_ENTRIES = 128;
   private static final int MAX_FACTS = 24;
   private static final long FRESH_MILLIS = Duration.ofDays(7).toMillis();
   private static final long MAX_STALE_MILLIS = Duration.ofDays(30).toMillis();

   private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(32, 0.75F, true);
   private Path loadedPath;
   private boolean loaded;

   private PersistentKnowledgeCache() {}

   synchronized Match get(String key) {
      if (key == null || key.isBlank()) return null;
      this.ensureLoaded();
      Entry entry = this.entries.get(key);
      if (entry == null) return null;
      long age = Math.max(0L, System.currentTimeMillis() - entry.updatedAtMillis());
      if (age > MAX_STALE_MILLIS) {
         this.entries.remove(key);
         this.save();
         return null;
      }
      GeoArticle article = entry.article();
      if (!cacheable(article)) return null;
      return new Match(article, age <= FRESH_MILLIS, entry.updatedAtMillis());
   }

   synchronized void put(String key, GeoArticle article) {
      if (key == null || key.isBlank() || !cacheable(article)) return;
      this.ensureLoaded();
      this.entries.put(key, Entry.from(article, System.currentTimeMillis()));
      this.prune(System.currentTimeMillis());
      this.save();
   }

   synchronized void invalidateCoordinates(double latitude, double longitude) {
      this.ensureLoaded();
      String suffix = String.format(java.util.Locale.ROOT, ":%.4f:%.4f", latitude, longitude);
      if (this.entries.entrySet().removeIf(entry -> entry.getKey().endsWith(suffix))) this.save();
   }

   synchronized void clear() {
      this.entries.clear();
      this.loaded = true;
      this.loadedPath = path();
      try { Files.deleteIfExists(this.loadedPath); }
      catch (Exception error) { TellusMinimap.LOGGER.debug("Failed to clear persistent encyclopedia cache", error); }
   }

   synchronized int size() {
      this.ensureLoaded();
      return this.entries.size();
   }

   private void ensureLoaded() {
      Path target = path();
      if (this.loaded && target.equals(this.loadedPath)) return;
      this.loaded = true;
      this.loadedPath = target;
      this.entries.clear();
      if (!Files.isRegularFile(target)) return;
      try (Reader reader = Files.newBufferedReader(target, StandardCharsets.UTF_8)) {
         JsonElement parsed = JsonParser.parseReader(reader);
         if (!parsed.isJsonObject()) return;
         JsonArray values = parsed.getAsJsonObject().getAsJsonArray("entries");
         if (values == null) return;
         long now = System.currentTimeMillis();
         for (JsonElement value : values) {
            if (value == null || !value.isJsonObject()) continue;
            JsonObject row = value.getAsJsonObject();
            String key = str(row, "key", 512);
            Entry entry = parse(row);
            if (!key.isBlank() && entry != null && now - entry.updatedAtMillis() <= MAX_STALE_MILLIS) {
               this.entries.put(key, entry);
            }
         }
         this.prune(now);
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Failed to read persistent encyclopedia cache {}", target, error);
      }
   }

   private void prune(long now) {
      this.entries.entrySet().removeIf(entry -> now - entry.getValue().updatedAtMillis() > MAX_STALE_MILLIS);
      if (this.entries.size() <= MAX_ENTRIES) return;
      List<Map.Entry<String, Entry>> ordered = new ArrayList<>(this.entries.entrySet());
      ordered.sort(Map.Entry.<String, Entry>comparingByValue(Comparator.comparingLong(Entry::updatedAtMillis)).reversed());
      this.entries.clear();
      for (int i = 0; i < Math.min(MAX_ENTRIES, ordered.size()); i++) {
         Map.Entry<String, Entry> entry = ordered.get(i);
         this.entries.put(entry.getKey(), entry.getValue());
      }
   }

   private void save() {
      Path target = path();
      try {
         Files.createDirectories(target.getParent());
         JsonObject root = new JsonObject();
         root.addProperty("schema", 1);
         root.addProperty("generated_at", Instant.now().toString());
         JsonArray values = new JsonArray();
         this.entries.entrySet().stream()
            .sorted(Map.Entry.<String, Entry>comparingByValue(Comparator.comparingLong(Entry::updatedAtMillis)).reversed())
            .forEach(entry -> values.add(toJson(entry.getKey(), entry.getValue())));
         root.add("entries", values);

         Path temporary = target.resolveSibling(target.getFileName().toString() + ".tmp");
         try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            GSON.toJson(root, writer);
         }
         try { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
         catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
         this.loadedPath = target;
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Failed to persist encyclopedia cache {}", target, error);
      }
   }

   private static JsonObject toJson(String key, Entry entry) {
      JsonObject row = new JsonObject();
      row.addProperty("key", key);
      row.addProperty("updated", entry.updatedAtMillis());
      row.addProperty("id", entry.id());
      row.addProperty("title", entry.title());
      row.addProperty("description", entry.description());
      row.addProperty("summary", entry.summary());
      row.addProperty("lat", entry.latitude());
      row.addProperty("lon", entry.longitude());
      row.addProperty("distance", entry.matchDistanceMeters());
      row.addProperty("image_url", entry.imageUrl());
      row.addProperty("image_caption", entry.imageCaption());
      row.addProperty("image_author", entry.imageAuthor());
      row.addProperty("image_license", entry.imageLicense());
      row.addProperty("source_name", entry.sourceName());
      row.addProperty("source_url", entry.sourceUrl());
      JsonArray facts = new JsonArray();
      for (GeoArticle.GeoFact fact : entry.facts()) {
         JsonObject item = new JsonObject();
         item.addProperty("label", fact.label());
         item.addProperty("value", fact.value());
         facts.add(item);
      }
      row.add("facts", facts);
      return row;
   }

   private static Entry parse(JsonObject row) {
      try {
         long updated = row.get("updated").getAsLong();
         double lat = number(row, "lat", Double.NaN);
         double lon = number(row, "lon", Double.NaN);
         double distance = number(row, "distance", Double.POSITIVE_INFINITY);
         if (!Double.isFinite(lat) || !Double.isFinite(lon)) return null;
         List<GeoArticle.GeoFact> facts = new ArrayList<>();
         JsonArray rawFacts = row.getAsJsonArray("facts");
         if (rawFacts != null) {
            for (JsonElement raw : rawFacts) {
               if (facts.size() >= MAX_FACTS) break;
               if (raw == null || !raw.isJsonObject()) continue;
               JsonObject item = raw.getAsJsonObject();
               String label = str(item, "label", 256);
               String value = str(item, "value", 4096);
               if (!label.isBlank() && !value.isBlank()) facts.add(new GeoArticle.GeoFact(label, value));
            }
         }
         Entry entry = new Entry(
            updated,
            str(row, "id", 1024),
            str(row, "title", 2048),
            str(row, "description", 8192),
            str(row, "summary", 32768),
            lat, lon, distance,
            str(row, "image_url", 4096),
            str(row, "image_caption", 4096),
            str(row, "image_author", 1024),
            str(row, "image_license", 512),
            str(row, "source_name", 512),
            str(row, "source_url", 4096),
            List.copyOf(facts)
         );
         return cacheable(entry.article()) ? entry : null;
      } catch (RuntimeException invalid) {
         return null;
      }
   }

   private static String str(JsonObject row, String key, int maxLength) {
      try {
         if (row == null || !row.has(key) || row.get(key).isJsonNull()) return "";
         String value = row.get(key).getAsString();
         if (value == null) return "";
         String safe = value.trim();
         return safe.length() <= maxLength ? safe : safe.substring(0, maxLength);
      } catch (RuntimeException ignored) {
         return "";
      }
   }

   private static double number(JsonObject row, String key, double fallback) {
      try { return row != null && row.has(key) ? row.get(key).getAsDouble() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }

   private static boolean cacheable(GeoArticle article) {
      if (article == null || article.isPlaceInfo() || article.title().isBlank()) return false;
      if (!Double.isFinite(article.latitude()) || !Double.isFinite(article.longitude())) return false;
      int body = article.summary().trim().length() + article.description().trim().length();
      return body >= 40 || !article.facts().isEmpty() || article.hasImage();
   }

   private static Path path() {
      return RuntimePaths.gameDir().resolve("tellus-minimap/cache/knowledge-articles.json");
   }

   record Match(GeoArticle article, boolean fresh, long updatedAtMillis) {}

   private record Entry(
      long updatedAtMillis,
      String id,
      String title,
      String description,
      String summary,
      double latitude,
      double longitude,
      double matchDistanceMeters,
      String imageUrl,
      String imageCaption,
      String imageAuthor,
      String imageLicense,
      String sourceName,
      String sourceUrl,
      List<GeoArticle.GeoFact> facts
   ) {
      static Entry from(GeoArticle article, long updatedAtMillis) {
         List<GeoArticle.GeoFact> safeFacts = article.facts().stream().limit(MAX_FACTS).toList();
         return new Entry(
            updatedAtMillis,
            trim(article.id(), 1024), trim(article.title(), 2048), trim(article.description(), 8192), trim(article.summary(), 32768),
            article.latitude(), article.longitude(), Double.isFinite(article.matchDistanceMeters()) ? article.matchDistanceMeters() : -1.0,
            trim(article.imageUrl(), 4096), trim(article.imageCaption(), 4096), trim(article.imageAuthor(), 1024), trim(article.imageLicense(), 512),
            trim(article.sourceName(), 512), trim(article.sourceUrl(), 4096), safeFacts
         );
      }

      GeoArticle article() {
         return new GeoArticle(
            id, title, description, summary, latitude, longitude, matchDistanceMeters < 0.0 ? Double.POSITIVE_INFINITY : matchDistanceMeters,
            imageUrl, imageCaption, imageAuthor, imageLicense, sourceName, sourceUrl, facts
         );
      }

      private static String trim(String value, int max) {
         String safe = value == null ? "" : value.trim();
         return safe.length() <= max ? safe : safe.substring(0, max);
      }
   }
}
