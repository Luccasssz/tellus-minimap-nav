package com.yucareux.tellusminimap.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.MapTileProviders;
import com.yucareux.tellusminimap.client.security.CredentialStore;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Application-level client configuration boundary.
 *
 * <p>This owns the shared config file, global Atlas/map-source endpoints, credential resolution,
 * and provider-selection persistence. Minimap presentation settings remain in the legacy
 * {@code TellusMinimapSettings} facade while callers migrate incrementally.</p>
 */
public final class ClientConfig {
   private static final String PREFIX = "tellusminimap.";
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
   private static final Path CONFIG_PATH = RuntimePaths.configDir().resolve("tellus-minimap.json");

   private ClientConfig() {}

   public static Path configPath() { return CONFIG_PATH; }

   /** Returns an isolated snapshot of the persisted config. */
   public static JsonObject readConfig() {
      if (!Files.isRegularFile(CONFIG_PATH)) return new JsonObject();
      try (Reader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
         return JsonParser.parseReader(reader).getAsJsonObject();
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to read client settings {}", CONFIG_PATH, error);
         return new JsonObject();
      }
   }

   /** Writes the shared config atomically and never re-persists legacy secret fields. */
   public static void writeConfig(JsonObject root) throws java.io.IOException {
      scrubLegacySecrets(root);
      Path parent = CONFIG_PATH.getParent();
      if (parent != null) Files.createDirectories(parent);
      Path temporary = CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName().toString() + ".tmp");
      try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
         GSON.toJson(root, writer);
      }
      try {
         Files.move(temporary, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException unsupported) {
         Files.move(temporary, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING);
      }
   }

   public static String configuredProviderId() {
      return stringValue(readConfig(), "provider", MapTileProviders.DEFAULT.id());
   }

   public static DistanceUnit configuredDistanceUnit() {
      String raw = stringValue(readConfig(), "distance_unit", "auto").trim().toUpperCase(Locale.ROOT);
      try { return DistanceUnit.valueOf(raw); }
      catch (IllegalArgumentException ignored) { return DistanceUnit.AUTO; }
   }

   public static synchronized void saveDistanceUnit(DistanceUnit unit) {
      JsonObject root = readConfig();
      root.addProperty("schema", 14);
      root.addProperty("distance_unit", (unit == null ? DistanceUnit.AUTO : unit).name().toLowerCase(Locale.ROOT));
      try { writeConfig(root); }
      catch (Exception error) { TellusMinimap.LOGGER.warn("Failed to save distance unit {}", CONFIG_PATH, error); }
   }

   public static synchronized void saveProvider(String providerId) {
      JsonObject root = readConfig();
      String safe = providerId == null || providerId.isBlank() || "auto".equalsIgnoreCase(providerId)
         ? MapTileProviders.DEFAULT.id() : providerId;
      root.addProperty("schema", 10);
      root.addProperty("provider", safe);
      root.remove("map_product");
      root.remove("shape");
      try {
         writeConfig(root);
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to save map provider {}", CONFIG_PATH, error);
      }
   }

   /** Global Atlas/Knowledge Gateway endpoint, e.g. https://atlas.example.net. */
   public static String configuredAtlasGlobalEndpoint() {
      String property = System.getProperty("tellusminimap.atlas.global", "").trim();
      return property.isBlank() ? stringValue(readConfig(), "atlas_global", "") : property;
   }

   /** Optional low-latency regional Atlas Gateway endpoint. */
   public static String configuredAtlasRegionalEndpoint() {
      String property = System.getProperty("tellusminimap.atlas.region", "").trim();
      if (property.isBlank()) property = System.getProperty("tellusminimap.atlas.china", "").trim();
      if (!property.isBlank()) return trimSlash(property);
      JsonObject config = readConfig();
      String regional = stringValue(config, "atlas_region", "");
      if (regional.isBlank()) regional = stringValue(config, "atlas_china", "");
      return trimSlash(regional);
   }

   /** @deprecated 0.3.x compatibility alias. */
   @Deprecated(forRemoval = false)
   public static String configuredAtlasChinaEndpoint() { return configuredAtlasRegionalEndpoint(); }

   public static List<String> configuredMediaProxyEndpoints() {
      LinkedHashSet<String> endpoints = new LinkedHashSet<>();
      addEndpointList(endpoints, System.getProperty("tellusminimap.media.proxy", ""));
      addEndpointList(endpoints, stringValue(readConfig(), "media_proxy", ""));
      addEndpointList(endpoints, configuredAtlasRegionalEndpoint());
      addEndpointList(endpoints, configuredAtlasGlobalEndpoint());
      return List.copyOf(endpoints);
   }

   public static String configuredMediaProxyEndpoint() {
      List<String> endpoints = configuredMediaProxyEndpoints();
      return endpoints.isEmpty() ? "" : endpoints.get(0);
   }

   public static List<String> configuredSearchEndpoints() {
      LinkedHashSet<String> endpoints = new LinkedHashSet<>();
      addEndpointList(endpoints, System.getProperty("tellusminimap.search.endpoint", ""));
      addEndpointList(endpoints, stringValue(readConfig(), "search_endpoint", ""));
      addEndpointList(endpoints, configuredAtlasRegionalEndpoint());
      addEndpointList(endpoints, configuredAtlasGlobalEndpoint());
      return List.copyOf(endpoints);
   }

   public static String configuredSearchEndpoint() {
      List<String> endpoints = configuredSearchEndpoints();
      return endpoints.isEmpty() ? "" : endpoints.get(0);
   }

   /** Optional user-owned reverse-geocoding endpoint. Empty means use the built-in automatic default chain. */
   public static String configuredReverseGeocodeEndpoint() {
      String property = System.getProperty("tellusminimap.geocoding.endpoint", "").trim();
      if (!property.isBlank()) return property;
      return stringValue(readConfig(), "reverse_geocode_endpoint", "").trim();
   }

   /** Persists the optional user-owned reverse-geocoding endpoint separately from encyclopedia settings. */
   public static synchronized void saveReverseGeocodeEndpoint(String endpoint) {
      JsonObject root = readConfig();
      root.addProperty("schema", 11);
      String safe = endpoint == null ? "" : endpoint.trim();
      if (safe.isBlank()) root.remove("reverse_geocode_endpoint");
      else root.addProperty("reverse_geocode_endpoint", safe);
      try {
         writeConfig(root);
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to save reverse-geocoding endpoint {}", CONFIG_PATH, error);
         throw new RuntimeException("Failed to save reverse-geocoding endpoint", error);
      }
   }

   public static String configuredTranslationGatewayEndpoint() {
      String property = System.getProperty("tellusminimap.translation.gateway", "").trim();
      if (!property.isBlank()) return trimSlash(property);
      return trimSlash(stringValue(readConfig(), "translation_gateway", ""));
   }

   /** @deprecated Compatibility alias from an unreleased 0.4 development snapshot. */
   @Deprecated(forRemoval = false)
   public static String configuredTranslationEndpoint() { return configuredTranslationGatewayEndpoint(); }

   public static String configuredAMapWebKey() {
      String property = CredentialStore.resolve("tellusminimap.amap.webKey");
      if (property.isBlank()) property = System.getProperty("tellusminimap.map.amapKey", "").trim();
      if (property.isBlank()) property = System.getProperty("tellus.amap.key", "").trim();
      return property;
   }

   public static String configuredBaiduMapAk() {
      String property = CredentialStore.resolve("tellusminimap.baidu.mapAk");
      if (property.isBlank()) property = System.getProperty("tellusminimap.baidu.ak", "").trim();
      return property;
   }

   public static String configuredBaiduBaikeApiKey() {
      return CredentialStore.resolve("tellusminimap.baike.baiduKey");
   }

   /** BigDataCloud server-side Reverse Geocoding key. The no-key client endpoint is intentionally not used for map coordinates. */
   public static String configuredBigDataCloudKey() {
      return CredentialStore.resolve("tellusminimap.bigdatacloud.key");
   }

   /** Optional Geoapify geocoding key. Free-plan attribution requirements still apply. */
   public static String configuredGeoapifyKey() {
      return CredentialStore.resolve("tellusminimap.geoapify.key");
   }

   /** Optional YouTube Data API v3 key used for video metadata search only. */
   public static String configuredYouTubeApiKey() {
      return CredentialStore.resolve("tellusminimap.youtube.apiKey");
   }

   public static String configuredAtlasGatewayToken() {
      return CredentialStore.resolve("tellusminimap.atlas.token");
   }

   public static String configuredBaiduBaikeEndpoint() {
      String property = System.getProperty("tellusminimap.baike.baiduEndpoint", "").trim();
      return property.isBlank()
         ? stringValue(readConfig(), "baidu_baike_endpoint", "https://appbuilder.baidu.com/v2/baike/lemma/get_content")
         : property;
   }


   /** Optional MediaWiki API base template. Use {lang} for the selected language, e.g. https://{lang}.wikipedia.org. */
   public static String configuredWikimediaApiBase() {
      String property = System.getProperty("tellusminimap.wikimedia.apiBase", "").trim();
      return trimSlash(property.isBlank() ? stringValue(readConfig(), "wikimedia_api_base", "https://{lang}.wikipedia.org") : property);
   }

   /** Persists non-secret encyclopedia/gateway endpoints in the ordinary client config. */
   public static synchronized void saveKnowledgeEndpoints(
      String baiduBaikeEndpoint, String atlasRegional, String atlasGlobal, String wikimediaApiBase
   ) {
      JsonObject root = readConfig();
      root.addProperty("schema", 10);
      putOrRemove(root, "baidu_baike_endpoint", baiduBaikeEndpoint);
      putOrRemove(root, "atlas_region", atlasRegional);
      putOrRemove(root, "atlas_global", atlasGlobal);
      String wiki = wikimediaApiBase == null ? "" : wikimediaApiBase.trim();
      if (wiki.isBlank() || "https://{lang}.wikipedia.org".equals(wiki)) root.remove("wikimedia_api_base");
      else root.addProperty("wikimedia_api_base", trimSlash(wiki));
      try {
         writeConfig(root);
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to save encyclopedia endpoints {}", CONFIG_PATH, error);
         throw new RuntimeException("Failed to save encyclopedia endpoints", error);
      }
   }

   public static GeocodingMode configuredGeocodingMode() {
      String raw = stringValue(readConfig(), "geocoding_mode", "auto_fast").trim().toUpperCase(Locale.ROOT);
      try { return GeocodingMode.valueOf(raw); }
      catch (IllegalArgumentException ignored) { return GeocodingMode.AUTO_FAST; }
   }

   public static synchronized void saveGeocodingMode(GeocodingMode mode) {
      JsonObject root = readConfig();
      root.addProperty("schema", 12);
      root.addProperty("geocoding_mode", (mode == null ? GeocodingMode.AUTO_FAST : mode).name().toLowerCase(Locale.ROOT));
      try { writeConfig(root); }
      catch (Exception error) { TellusMinimap.LOGGER.warn("Failed to save geocoding mode {}", CONFIG_PATH, error); }
   }

   public static VideoDiscoveryMode configuredVideoDiscoveryMode() {
      String raw = stringValue(readConfig(), "video_discovery_mode", "safe_auto").trim().toUpperCase(Locale.ROOT);
      try { return VideoDiscoveryMode.valueOf(raw); }
      catch (IllegalArgumentException ignored) { return VideoDiscoveryMode.SAFE_AUTO; }
   }

   public static synchronized void saveVideoDiscoveryMode(VideoDiscoveryMode mode) {
      JsonObject root = readConfig();
      root.addProperty("schema", 12);
      root.addProperty("video_discovery_mode", (mode == null ? VideoDiscoveryMode.SAFE_AUTO : mode).name().toLowerCase(Locale.ROOT));
      try { writeConfig(root); }
      catch (Exception error) { TellusMinimap.LOGGER.warn("Failed to save video discovery mode {}", CONFIG_PATH, error); }
   }


   /** Player-facing source selection. Selection is independent from credentials: a selected keyed
    * source simply stays dormant until a key is configured, then becomes active automatically. */
   public static boolean geocodingSourceEnabled(String id) {
      String safe = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
      return booleanValue(readConfig(), "geocoding_source_" + safe, switch (safe) {
         case "public", "bigdatacloud", "geoapify", "amap", "atlas", "custom" -> true;
         default -> false;
      });
   }

   public static synchronized void saveGeocodingSourceEnabled(String id, boolean enabled) {
      String safe = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
      if (safe.isBlank()) return;
      JsonObject root = readConfig();
      root.addProperty("schema", 13);
      root.addProperty("geocoding_source_" + safe, enabled);
      // Choosing sources is the normal-player model. It also exits the old public-only compatibility
      // mode so changing an unrelated setting cannot silently make configured fast sources disappear.
      root.addProperty("geocoding_mode", GeocodingMode.AUTO_FAST.name().toLowerCase(Locale.ROOT));
      try { writeConfig(root); }
      catch (Exception error) { TellusMinimap.LOGGER.warn("Failed to save geocoding source {}", safe, error); }
   }

   /** Restores the normal-player source choices without touching any stored API keys. */
   public static synchronized void restoreRecommendedDataSources() {
      JsonObject root = readConfig();
      root.addProperty("schema", 13);
      for (String id : List.of("public", "bigdatacloud", "geoapify", "amap", "atlas", "custom")) {
         root.addProperty("geocoding_source_" + id, true);
      }
      root.addProperty("geocoding_mode", GeocodingMode.AUTO_FAST.name().toLowerCase(Locale.ROOT));
      root.addProperty("knowledge_web_fallback", false);
      for (String id : List.of("wikimedia", "baidu", "atlas_global", "atlas_regional")) root.addProperty("knowledge_source_" + id, true);
      for (String id : List.of("baidu", "atlas", "mediawiki")) root.addProperty("knowledge_web_source_" + id, true);
      root.addProperty("knowledge_policy", KnowledgePolicy.SMART.name().toLowerCase(Locale.ROOT));
      root.addProperty("video_discovery_mode", VideoDiscoveryMode.SAFE_AUTO.name().toLowerCase(Locale.ROOT));
      root.addProperty("neutral_media_filter", true);
      try { writeConfig(root); }
      catch (Exception error) { TellusMinimap.LOGGER.warn("Failed to restore recommended data sources {}", CONFIG_PATH, error); }
   }

   /** Optional location image card shown when the HUD enters a new named place. Default off. */
   public static boolean locationImageCardEnabled() {
      return booleanValue(readConfig(), "location_image_card", false);
   }

   public static synchronized void saveLocationImageCardEnabled(boolean enabled) {
      saveBoolean("location_image_card", enabled);
   }

   /** Optional compact encyclopedia card beside a selected marker on the large map. Default off. */
   public static boolean mapKnowledgeCardEnabled() {
      return booleanValue(readConfig(), "map_knowledge_card", false);
   }

   public static synchronized void saveMapKnowledgeCardEnabled(boolean enabled) {
      saveBoolean("map_knowledge_card", enabled);
   }

   /** Conservative video-only topic filter. It does not alter factual encyclopedia text. */
   public static boolean neutralMediaFilterEnabled() {
      return booleanValue(readConfig(), "neutral_media_filter", true);
   }

   public static synchronized void saveNeutralMediaFilter(boolean enabled) {
      saveBoolean("neutral_media_filter", enabled);
   }

   /** Experimental public HTML encyclopedia fallback. Default false to fail closed on site terms/robots changes. */
   public static boolean allowPublicKnowledgeWebFallback() {
      return booleanValue(readConfig(), "knowledge_web_fallback", false);
   }

   public static synchronized void savePublicKnowledgeWebFallback(boolean enabled) {
      saveBoolean("knowledge_web_fallback", enabled);
   }

   /** TM52.2 player-selectable encyclopedia providers. Selection never depends on the place country. */
   public static boolean knowledgeSourceEnabled(String id) {
      String safe = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
      return booleanValue(readConfig(), "knowledge_source_" + safe, switch (safe) {
         case "wikimedia", "baidu", "atlas_global", "atlas_regional" -> true;
         default -> false;
      });
   }

   public static synchronized void saveKnowledgeSourceEnabled(String id, boolean enabled) {
      String safe = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
      if (safe.isBlank()) return;
      saveBoolean("knowledge_source_" + safe, enabled);
   }

   /** Web-page supplements are separate from normal structured encyclopedia providers. */
   public static boolean knowledgeWebSourceEnabled(String id) {
      String safe = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
      return booleanValue(readConfig(), "knowledge_web_source_" + safe, switch (safe) {
         case "baidu", "atlas", "mediawiki" -> true;
         default -> false;
      });
   }

   public static synchronized void saveKnowledgeWebSourceEnabled(String id, boolean enabled) {
      String safe = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
      if (safe.isBlank()) return;
      saveBoolean("knowledge_web_source_" + safe, enabled);
   }

   public static KnowledgePolicy configuredKnowledgePolicy() {
      return configuredKnowledgePolicy(readConfig());
   }

   public static synchronized void saveKnowledgePolicy(KnowledgePolicy policy) {
      JsonObject root = readConfig();
      root.addProperty("schema", 10);
      root.addProperty("knowledge_policy", (policy == null ? KnowledgePolicy.SMART : policy).name().toLowerCase(Locale.ROOT));
      root.remove("encyclopedia_source");
      try {
         writeConfig(root);
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to save knowledge policy {}", CONFIG_PATH, error);
      }
   }

   public static KnowledgePolicy configuredKnowledgePolicy(JsonObject config) {
      String raw = stringValue(config, "knowledge_policy", "").trim();
      if (raw.isBlank()) raw = System.getProperty(PREFIX + "knowledgePolicy", "").trim();
      if (raw.isBlank()) raw = stringValue(config, "encyclopedia_source", "auto").trim();
      String normalized = raw.toUpperCase(Locale.ROOT);
      if (normalized.equals("AUTO") || normalized.equals("DOMESTIC") || normalized.equals("INTERNATIONAL")) {
         return KnowledgePolicy.SMART;
      }
      try { return KnowledgePolicy.valueOf(normalized); }
      catch (IllegalArgumentException ignored) { return KnowledgePolicy.SMART; }
   }


   private static synchronized void saveBoolean(String key, boolean value) {
      JsonObject root = readConfig();
      root.addProperty("schema", 12);
      root.addProperty(key, value);
      try { writeConfig(root); }
      catch (Exception error) { TellusMinimap.LOGGER.warn("Failed to save {} to {}", key, CONFIG_PATH, error); }
   }

   private static boolean booleanValue(JsonObject root, String key, boolean fallback) {
      try { return root.has(key) ? root.get(key).getAsBoolean() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }

   private static void putOrRemove(JsonObject root, String key, String value) {
      String safe = value == null ? "" : value.trim();
      if (safe.isBlank()) root.remove(key);
      else root.addProperty(key, trimSlash(safe));
   }

   private static void scrubLegacySecrets(JsonObject root) {
      root.remove("amap_web_key");
      root.remove("baidu_map_ak");
      root.remove("baidu_baike_api_key");
      root.remove("atlas_token");
   }

   private static void addEndpointList(LinkedHashSet<String> endpoints, String raw) {
      if (raw == null || raw.isBlank()) return;
      for (String value : raw.split("[,;\\s]+")) {
         String normalized = trimSlash(value);
         if (!normalized.isBlank()) endpoints.add(normalized);
      }
   }

   private static String trimSlash(String value) {
      String safe = value == null ? "" : value.trim();
      while (safe.endsWith("/")) safe = safe.substring(0, safe.length() - 1);
      return safe;
   }

   private static String stringValue(JsonObject root, String key, String fallback) {
      try { return root.has(key) ? root.get(key).getAsString() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }
}
