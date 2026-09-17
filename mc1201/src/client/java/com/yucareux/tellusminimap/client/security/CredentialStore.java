package com.yucareux.tellusminimap.client.security;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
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
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Unified client-side credential store for map, geocoding, encyclopedia and Atlas credentials.
 *
 * <p>JVM system properties always take precedence. Local values are kept out of the ordinary
 * minimap settings file and written transactionally. The store is plaintext, not encryption; on
 * POSIX filesystems owner-only read/write permissions are applied when supported.</p>
 */
public final class CredentialStore {
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
   private static final Map<String, String> LOCAL = new LinkedHashMap<>();
   private static Path loadedPath;
   private static boolean loaded;

   private CredentialStore() {}

   public static synchronized String resolve(String propertyName) {
      String name = normalize(propertyName);
      if (name.isBlank()) return "";
      String system = System.getProperty(name, "").trim();
      if (!system.isBlank()) return system;
      ensureLoaded();
      return LOCAL.getOrDefault(name, "");
   }

   public static synchronized String localValue(String propertyName) {
      String name = normalize(propertyName);
      if (name.isBlank()) return "";
      ensureLoaded();
      return LOCAL.getOrDefault(name, "");
   }

   public static boolean systemOverride(String propertyName) {
      String name = normalize(propertyName);
      return !name.isBlank() && !System.getProperty(name, "").trim().isBlank();
   }

   public static synchronized Source source(String propertyName) {
      String name = normalize(propertyName);
      if (name.isBlank()) return Source.NONE;
      if (systemOverride(name)) return Source.SYSTEM_PROPERTY;
      ensureLoaded();
      return LOCAL.getOrDefault(name, "").isBlank() ? Source.NONE : Source.LOCAL_CONFIG;
   }

   public static synchronized void setLocal(String propertyName, String value) {
      String name = normalize(propertyName);
      if (name.isBlank()) throw new IllegalArgumentException("Credential property name cannot be blank");
      ensureLoaded();
      boolean existed = LOCAL.containsKey(name);
      String previous = LOCAL.get(name);
      String safe = value == null ? "" : value.trim();
      if (safe.isBlank()) LOCAL.remove(name); else LOCAL.put(name, safe);
      try {
         persist();
      } catch (PersistenceException failure) {
         if (existed) LOCAL.put(name, previous); else LOCAL.remove(name);
         throw failure;
      }
   }

   public static synchronized void setLocalBatch(Map<String, String> values) {
      if (values == null || values.isEmpty()) return;
      ensureLoaded();
      Map<String, String> previous = new LinkedHashMap<>(LOCAL);
      for (Map.Entry<String, String> entry : values.entrySet()) {
         String name = normalize(entry.getKey());
         if (name.isBlank()) throw new IllegalArgumentException("Credential property name cannot be blank");
         String safe = entry.getValue() == null ? "" : entry.getValue().trim();
         if (safe.isBlank()) LOCAL.remove(name); else LOCAL.put(name, safe);
      }
      try {
         persist();
      } catch (PersistenceException failure) {
         LOCAL.clear();
         LOCAL.putAll(previous);
         throw failure;
      }
   }

   public static synchronized void clearLocal(String propertyName) { setLocal(propertyName, ""); }

   public static Path path() { return RuntimePaths.configDir().resolve("tellus-minimap-credentials.json"); }

   private static void ensureLoaded() {
      Path current = path().toAbsolutePath().normalize();
      if (loaded && current.equals(loadedPath)) return;
      LOCAL.clear();
      loaded = true;
      loadedPath = current;
      if (Files.isRegularFile(current)) readCredentialFile(current);
      migrateLegacyMapKeyFile();
      migrateLegacySettingsSecrets();
   }

   private static void readCredentialFile(Path file) {
      try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
         JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
         JsonObject keys = root.has("keys") && root.get("keys").isJsonObject() ? root.getAsJsonObject("keys") : new JsonObject();
         for (Map.Entry<String, JsonElement> entry : keys.entrySet()) {
            if (!entry.getValue().isJsonPrimitive()) continue;
            String name = normalize(entry.getKey());
            String value = entry.getValue().getAsString().trim();
            if (!name.isBlank() && !value.isBlank()) LOCAL.put(name, value);
         }
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to read credential configuration {}", file, error);
      }
   }

   private static void migrateLegacyMapKeyFile() {
      Path legacy = RuntimePaths.configDir().resolve("tellus-minimap-map-keys.json").toAbsolutePath().normalize();
      if (!Files.isRegularFile(legacy)) return;
      boolean changed = false;
      try (Reader reader = Files.newBufferedReader(legacy, StandardCharsets.UTF_8)) {
         JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
         JsonObject keys = root.has("keys") && root.get("keys").isJsonObject() ? root.getAsJsonObject("keys") : new JsonObject();
         for (Map.Entry<String, JsonElement> entry : keys.entrySet()) {
            if (!entry.getValue().isJsonPrimitive()) continue;
            String name = normalize(entry.getKey());
            String value = entry.getValue().getAsString().trim();
            if (!name.isBlank() && !value.isBlank() && !LOCAL.containsKey(name)) {
               LOCAL.put(name, value);
               changed = true;
            }
         }
         // Persist first. Only remove the legacy copy once the new file is durable.
         if (changed || !Files.isRegularFile(path())) persist();
         Files.deleteIfExists(legacy);
         TellusMinimap.LOGGER.info("Migrated legacy Tellus Minimap map credentials to {}", path());
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Could not migrate legacy map credentials {}; leaving the legacy file intact", legacy, error);
      }
   }

   private static void migrateLegacySettingsSecrets() {
      Path settings = RuntimePaths.configDir().resolve("tellus-minimap.json").toAbsolutePath().normalize();
      if (!Files.isRegularFile(settings)) return;
      try {
         JsonObject root;
         try (Reader reader = Files.newBufferedReader(settings, StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
         }
         boolean moved = false;
         moved |= migrateField(root, "amap_web_key", "tellusminimap.amap.webKey");
         moved |= migrateField(root, "baidu_map_ak", "tellusminimap.baidu.mapAk");
         moved |= migrateField(root, "baidu_baike_api_key", "tellusminimap.baike.baiduKey");
         if (!moved) return;

         // Commit credentials before scrubbing their old copies.
         persist();
         root.remove("amap_web_key");
         root.remove("baidu_map_ak");
         root.remove("baidu_baike_api_key");
         writeJsonAtomic(settings, root, false);
         TellusMinimap.LOGGER.info("Migrated legacy AMap/Baidu secrets out of ordinary Tellus Minimap settings");
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Could not migrate legacy secrets from {}; leaving the settings file intact", settings, error);
      }
   }

   private static boolean migrateField(JsonObject root, String oldField, String property) {
      if (!root.has(oldField) || !root.get(oldField).isJsonPrimitive()) return false;
      String value = root.get(oldField).getAsString().trim();
      if (!value.isBlank() && !LOCAL.containsKey(property)) LOCAL.put(property, value);
      return true;
   }

   private static void persist() {
      Path target = path().toAbsolutePath().normalize();
      try {
         JsonObject root = new JsonObject();
         root.addProperty("schema", 1);
         JsonObject keys = new JsonObject();
         LOCAL.forEach(keys::addProperty);
         root.add("keys", keys);
         writeJsonAtomic(target, root, true);
         loadedPath = target;
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to save credential configuration {}", target, error);
         throw new PersistenceException("Failed to save credential configuration", error);
      }
   }

   private static void writeJsonAtomic(Path target, JsonObject root, boolean restrict) throws java.io.IOException {
      Path parent = target.getParent();
      if (parent != null) Files.createDirectories(parent);
      Path temporary = target.resolveSibling(target.getFileName().toString() + ".tmp");
      try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) { GSON.toJson(root, writer); }
      if (restrict) restrictOwnerOnly(temporary);
      try {
         Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException unsupported) {
         Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
      }
      if (restrict) restrictOwnerOnly(target);
   }

   private static void restrictOwnerOnly(Path path) {
      try {
         Files.setPosixFilePermissions(path, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
      } catch (UnsupportedOperationException | java.io.IOException ignored) {
         // Windows and some virtual filesystems do not expose POSIX permissions.
      }
   }

   private static String normalize(String value) { return value == null ? "" : value.trim(); }

   public enum Source { NONE, LOCAL_CONFIG, SYSTEM_PROPERTY }

   public static final class PersistenceException extends RuntimeException {
      public PersistenceException(String message, Throwable cause) { super(message, cause); }
   }
}
