package com.yucareux.tellusminimap.client.widget.map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import com.yucareux.tellusminimap.world.data.source.Geocoder;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Recent player-selected search results. This is history/cache, not packaged offline geodata. */
final class SearchHistoryStore {
   static final SearchHistoryStore INSTANCE = new SearchHistoryStore();
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
   private static final int MAX_ENTRIES = 64;
   private final List<Entry> entries = new ArrayList<>();
   private boolean loaded;
   private Path loadedPath;

   private SearchHistoryStore() {}

   synchronized Geocoder.Suggestion[] suggest(String query, int limit) {
      this.ensureLoaded();
      String needle = fold(query);
      if (needle.isBlank()) return new Geocoder.Suggestion[0];
      return this.entries.stream()
         .filter(entry -> entry.matches(needle))
         .sorted(Comparator.<Entry>comparingInt(entry -> entry.prefixMatch(needle) ? 0 : 1)
            .thenComparing(Comparator.comparingLong(Entry::usedAt).reversed()))
         .limit(Math.max(1, limit))
         .map(Entry::suggestion)
         .toArray(Geocoder.Suggestion[]::new);
   }

   synchronized int size() { this.ensureLoaded(); return this.entries.size(); }

   synchronized void clear() {
      this.ensureLoaded();
      this.entries.clear();
      try { Files.deleteIfExists(path()); }
      catch (Exception error) { TellusMinimap.LOGGER.debug("Failed to clear search history", error); }
   }

   synchronized void remember(Geocoder.Suggestion suggestion) {
      if (suggestion == null || suggestion.displayName() == null || suggestion.displayName().isBlank()) return;
      if (!Double.isFinite(suggestion.latitude()) || !Double.isFinite(suggestion.longitude())) return;
      this.ensureLoaded();
      long lat = Math.round(suggestion.latitude() * 10000.0);
      long lon = Math.round(suggestion.longitude() * 10000.0);
      this.entries.removeIf(entry -> Math.round(entry.latitude() * 10000.0) == lat && Math.round(entry.longitude() * 10000.0) == lon);
      this.entries.add(new Entry(
         bounded(suggestion.displayName(), 512), bounded(suggestion.context(), 1024),
         suggestion.latitude(), suggestion.longitude(), System.currentTimeMillis()
      ));
      this.entries.sort(Comparator.comparingLong(Entry::usedAt).reversed());
      if (this.entries.size() > MAX_ENTRIES) this.entries.subList(MAX_ENTRIES, this.entries.size()).clear();
      this.save();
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
         for (JsonElement value : values) {
            if (!value.isJsonObject()) continue;
            JsonObject row = value.getAsJsonObject();
            String name = str(row, "name"), context = str(row, "context");
            double lat = number(row, "lat"), lon = number(row, "lon");
            long used = longNumber(row, "used");
            if (!name.isBlank() && Double.isFinite(lat) && Double.isFinite(lon)) this.entries.add(new Entry(name, context, lat, lon, used));
         }
         this.entries.sort(Comparator.comparingLong(Entry::usedAt).reversed());
         if (this.entries.size() > MAX_ENTRIES) this.entries.subList(MAX_ENTRIES, this.entries.size()).clear();
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Failed to read search history {}", target, error);
      }
   }

   private void save() {
      Path target = path();
      try {
         Files.createDirectories(target.getParent());
         JsonObject root = new JsonObject();
         root.addProperty("schema", 1);
         JsonArray values = new JsonArray();
         for (Entry entry : this.entries) {
            JsonObject row = new JsonObject();
            row.addProperty("name", entry.name());
            row.addProperty("context", entry.context());
            row.addProperty("lat", entry.latitude());
            row.addProperty("lon", entry.longitude());
            row.addProperty("used", entry.usedAt());
            values.add(row);
         }
         root.add("entries", values);
         Path temporary = target.resolveSibling(target.getFileName().toString() + ".tmp");
         try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) { GSON.toJson(root, writer); }
         try { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
         catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Failed to save search history {}", target, error);
      }
   }

   private static Path path() { return RuntimePaths.gameDir().resolve("tellus-minimap/cache/search-history.json"); }
   private static String str(JsonObject row, String key) { try { return row.has(key) ? row.get(key).getAsString() : ""; } catch (RuntimeException ignored) { return ""; } }
   private static double number(JsonObject row, String key) { try { return row.get(key).getAsDouble(); } catch (RuntimeException ignored) { return Double.NaN; } }
   private static long longNumber(JsonObject row, String key) { try { return row.get(key).getAsLong(); } catch (RuntimeException ignored) { return 0L; } }
   private static String bounded(String value, int max) {
      if (value == null) return "";
      String safe = value.trim();
      return safe.length() <= max ? safe : safe.substring(0, max);
   }

   private static String fold(String value) {
      if (value == null) return "";
      String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).trim();
      return normalized.replaceAll("\\s+", " ");
   }

   private record Entry(String name, String context, double latitude, double longitude, long usedAt) {
      Geocoder.Suggestion suggestion() { return new Geocoder.Suggestion(name, context, latitude, longitude); }
      boolean prefixMatch(String query) { return fold(name).startsWith(query) || fold(context).startsWith(query); }
      boolean matches(String query) { return fold(name).contains(query) || fold(context).contains(query); }
   }
}
