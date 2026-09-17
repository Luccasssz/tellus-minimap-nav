package com.yucareux.tellusminimap.client.geo;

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
import java.util.List;
import java.util.Locale;

/**
 * Small stale-while-revalidate cache for place labels that were already resolved online.
 *
 * <p>This is deliberately <b>not</b> an offline gazetteer. Tellus never ships geographic names in
 * the mod. The file only remembers successful responses the player has already received, allowing
 * the HUD to render a stable last-known label immediately while an online refresh runs.</p>
 */
final class PersistentPlaceCache {
   static final PersistentPlaceCache INSTANCE = new PersistentPlaceCache();
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
   private static final int MAX_ENTRIES = 512;
   private static final long TTL_MILLIS = Duration.ofDays(14).toMillis();
   private static final long MAX_STALE_MILLIS = Duration.ofDays(45).toMillis();

   private final List<Entry> entries = new ArrayList<>();
   private Path loadedPath;
   private boolean loaded;

   private PersistentPlaceCache() {}

   synchronized Match nearest(double latitude, double longitude, Locale locale, double maxDistanceMeters) {
      this.ensureLoaded();
      String localeTag = localeTag(locale);
      long now = System.currentTimeMillis();
      Entry best = null;
      double bestDistance = Math.max(1.0, maxDistanceMeters);
      for (Entry entry : this.entries) {
         if (!entry.locale().equals(localeTag)) continue;
         if (now - entry.updatedAtMillis() > MAX_STALE_MILLIS) continue;
         double distance = distanceMeters(latitude, longitude, entry.latitude(), entry.longitude());
         if (distance <= bestDistance) {
            best = entry;
            bestDistance = distance;
         }
      }
      if (best == null) return null;
      boolean fresh = now - best.updatedAtMillis() <= TTL_MILLIS;
      return new Match(best.label(), best.latitude(), best.longitude(), fresh, best.updatedAtMillis());
   }

   synchronized void put(double latitude, double longitude, Locale locale, AddressLabel label) {
      if (label == null || !label.hasAddress() || !Double.isFinite(latitude) || !Double.isFinite(longitude)) return;
      this.ensureLoaded();
      String tag = localeTag(locale);
      long now = System.currentTimeMillis();
      long bucket = bucketKey(latitude, longitude, tag);
      this.entries.removeIf(entry -> entry.bucketKey() == bucket && entry.locale().equals(tag));
      this.entries.add(new Entry(
         bucket, latitude, longitude, tag, now,
         label.country(), label.level1(), label.level2(), label.level3(), label.display(), label.provider()
      ));
      this.prune(now);
      this.save();
   }

   synchronized void clear() {
      this.entries.clear();
      this.loaded = true;
      this.loadedPath = path();
      try { Files.deleteIfExists(this.loadedPath); }
      catch (Exception error) { TellusMinimap.LOGGER.debug("Failed to clear persistent place cache", error); }
   }

   synchronized int size() {
      this.ensureLoaded();
      return this.entries.size();
   }

   private void ensureLoaded() {
      Path target = path();
      if (this.loaded && target.equals(this.loadedPath)) return;
      this.entries.clear();
      this.loaded = true;
      this.loadedPath = target;
      if (!Files.isRegularFile(target)) return;
      try (Reader reader = Files.newBufferedReader(target, StandardCharsets.UTF_8)) {
         JsonElement parsed = JsonParser.parseReader(reader);
         if (!parsed.isJsonObject()) return;
         JsonArray values = parsed.getAsJsonObject().getAsJsonArray("entries");
         if (values == null) return;
         long now = System.currentTimeMillis();
         for (JsonElement value : values) {
            if (!value.isJsonObject()) continue;
            Entry entry = parse(value.getAsJsonObject());
            if (entry != null && now - entry.updatedAtMillis() <= MAX_STALE_MILLIS) this.entries.add(entry);
         }
         this.prune(now);
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Failed to read persistent place cache {}", target, error);
      }
   }

   private void prune(long now) {
      this.entries.removeIf(entry -> now - entry.updatedAtMillis() > MAX_STALE_MILLIS);
      if (this.entries.size() <= MAX_ENTRIES) return;
      this.entries.sort(Comparator.comparingLong(Entry::updatedAtMillis).reversed());
      this.entries.subList(MAX_ENTRIES, this.entries.size()).clear();
   }

   private void save() {
      Path target = path();
      try {
         Files.createDirectories(target.getParent());
         JsonObject root = new JsonObject();
         root.addProperty("schema", 1);
         root.addProperty("generated_at", Instant.now().toString());
         JsonArray values = new JsonArray();
         this.entries.stream().sorted(Comparator.comparingLong(Entry::updatedAtMillis).reversed()).forEach(entry -> {
            JsonObject row = new JsonObject();
            row.addProperty("bucket", entry.bucketKey());
            row.addProperty("lat", entry.latitude());
            row.addProperty("lon", entry.longitude());
            row.addProperty("locale", entry.locale());
            row.addProperty("updated", entry.updatedAtMillis());
            row.addProperty("country", entry.country());
            row.addProperty("level1", entry.level1());
            row.addProperty("level2", entry.level2());
            row.addProperty("level3", entry.level3());
            row.addProperty("display", entry.display());
            row.addProperty("provider", entry.provider());
            values.add(row);
         });
         root.add("entries", values);
         Path temporary = target.resolveSibling(target.getFileName().toString() + ".tmp");
         try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            GSON.toJson(root, writer);
         }
         try { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
         catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
         this.loadedPath = target;
      } catch (Exception error) {
         TellusMinimap.LOGGER.debug("Failed to persist place cache {}", target, error);
      }
   }

   private static Entry parse(JsonObject row) {
      try {
         long bucket = row.get("bucket").getAsLong();
         double lat = row.get("lat").getAsDouble();
         double lon = row.get("lon").getAsDouble();
         if (!Double.isFinite(lat) || !Double.isFinite(lon)) return null;
         String locale = str(row, "locale");
         long updated = row.get("updated").getAsLong();
         Entry entry = new Entry(bucket, lat, lon, locale, updated,
            str(row, "country"), str(row, "level1"), str(row, "level2"), str(row, "level3"), str(row, "display"), str(row, "provider"));
         return entry.label().hasAddress() ? entry : null;
      } catch (RuntimeException invalid) { return null; }
   }

   private static String str(JsonObject row, String key) {
      try { return row.has(key) && !row.get(key).isJsonNull() ? row.get(key).getAsString() : ""; }
      catch (RuntimeException ignored) { return ""; }
   }

   private static Path path() {
      return RuntimePaths.gameDir().resolve("tellus-minimap/cache/place-labels.json");
   }

   private static long bucketKey(double latitude, double longitude, String localeTag) {
      long lat = Math.round((latitude + 90.0) * 1000.0);
      long lon = Math.round((longitude + 180.0) * 1000.0);
      return (lat << 22) ^ lon ^ ((long)localeTag.hashCode() << 32);
   }

   private static String localeTag(Locale locale) {
      Locale safe = locale == null ? Locale.getDefault() : locale;
      String tag = safe.toLanguageTag();
      return tag == null ? "" : tag.toLowerCase(Locale.ROOT);
   }

   private static double distanceMeters(double latA, double lonA, double latB, double lonB) {
      double aLat = Math.toRadians(latA), bLat = Math.toRadians(latB);
      double dLat = Math.toRadians(latB - latA), dLon = Math.toRadians(lonB - lonA);
      double sinLat = Math.sin(dLat / 2.0), sinLon = Math.sin(dLon / 2.0);
      double h = sinLat * sinLat + Math.cos(aLat) * Math.cos(bLat) * sinLon * sinLon;
      return 12_742_000.0 * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0.0, 1.0 - h)));
   }

   record Match(AddressLabel label, double latitude, double longitude, boolean fresh, long updatedAtMillis) {}

   private record Entry(
      long bucketKey, double latitude, double longitude, String locale, long updatedAtMillis,
      String country, String level1, String level2, String level3, String display, String provider
   ) {
      AddressLabel label() { return new AddressLabel(country, level1, level2, level3, display, provider, false); }
   }
}
