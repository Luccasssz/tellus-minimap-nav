package com.yucareux.tellusminimap.client.minimap;

import com.google.gson.JsonObject;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.client.map.MapTileProviders;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import java.nio.file.Path;
import java.util.Locale;
import net.minecraft.util.Mth;

/**
 * Persistent client configuration.
 *
 * <p>The minimap uses a rectangular layout. Legacy {@code shape=circle} settings are accepted
 * during migration but are not persisted again. Knowledge selection is a global provider policy
 * rather than a region-dependent switch.</p>
 */
public final class TellusMinimapSettings {
   private static final String PREFIX = "tellusminimap.";
   private static final TellusMinimapSettings INSTANCE = load();

   private final boolean enabled;
   private final int width;
   private final int height;
   private final int xMargin;
   private final int yMargin;
   private final int zoom;
   private final float opacity;
   private final double worldScale;
   private final Anchor anchor;
   private final Theme theme;
   private final boolean showCompass;
   private final boolean showPlayerMarker;
   private final boolean showLocationLabel;
   private final boolean showOtherPlayers;
   private final boolean geocodingEnabled;
   private final boolean encyclopediaEnabled;
   private final KnowledgePolicy knowledgePolicy;
   private final boolean arrivalPreviewEnabled;
   private final boolean reducedMotion;
   private final int addressUpdateSeconds;
   private final double addressUpdateDistanceMeters;
   private final boolean overworldOnly;
   private final MapTileProvider provider;

   private TellusMinimapSettings(
      boolean enabled, int width, int height, int xMargin, int yMargin, int zoom, float opacity,
      double worldScale, Anchor anchor, Theme theme, boolean showCompass,
      boolean showPlayerMarker, boolean showLocationLabel, boolean showOtherPlayers,
      boolean geocodingEnabled, boolean encyclopediaEnabled, KnowledgePolicy knowledgePolicy,
      boolean arrivalPreviewEnabled, boolean reducedMotion, int addressUpdateSeconds, double addressUpdateDistanceMeters,
      boolean overworldOnly, MapTileProvider provider
   ) {
      this.enabled = enabled;
      this.width = width;
      this.height = height;
      this.xMargin = xMargin;
      this.yMargin = yMargin;
      this.zoom = zoom;
      this.opacity = opacity;
      this.worldScale = worldScale;
      this.anchor = anchor;
      this.theme = theme;
      this.showCompass = showCompass;
      this.showPlayerMarker = showPlayerMarker;
      this.showLocationLabel = showLocationLabel;
      this.showOtherPlayers = showOtherPlayers;
      this.geocodingEnabled = geocodingEnabled;
      this.encyclopediaEnabled = encyclopediaEnabled;
      this.knowledgePolicy = knowledgePolicy == null ? KnowledgePolicy.SMART : knowledgePolicy;
      this.arrivalPreviewEnabled = arrivalPreviewEnabled;
      this.reducedMotion = reducedMotion;
      this.addressUpdateSeconds = addressUpdateSeconds;
      this.addressUpdateDistanceMeters = addressUpdateDistanceMeters;
      this.overworldOnly = overworldOnly;
      this.provider = provider;
   }

   public static TellusMinimapSettings get() { return INSTANCE; }
   public static Path configPath() { return ClientConfig.configPath(); }
   public static String configuredProviderId() { return ClientConfig.configuredProviderId(); }

   /** Compatibility facade for application-level Atlas configuration. */
   public static String configuredAtlasGlobalEndpoint() { return ClientConfig.configuredAtlasGlobalEndpoint(); }
   public static String configuredAtlasRegionalEndpoint() { return ClientConfig.configuredAtlasRegionalEndpoint(); }
   /** @deprecated 0.3.x compatibility alias. */
   @Deprecated(forRemoval = false)
   public static String configuredAtlasChinaEndpoint() { return ClientConfig.configuredAtlasChinaEndpoint(); }
   public static java.util.List<String> configuredMediaProxyEndpoints() { return ClientConfig.configuredMediaProxyEndpoints(); }
   public static String configuredMediaProxyEndpoint() { return ClientConfig.configuredMediaProxyEndpoint(); }
   public static java.util.List<String> configuredSearchEndpoints() { return ClientConfig.configuredSearchEndpoints(); }
   public static String configuredSearchEndpoint() { return ClientConfig.configuredSearchEndpoint(); }
   public static String configuredTranslationGatewayEndpoint() { return ClientConfig.configuredTranslationGatewayEndpoint(); }
   /** @deprecated Compatibility alias from an unreleased 0.4 development snapshot. */
   @Deprecated(forRemoval = false)
   public static String configuredTranslationEndpoint() { return ClientConfig.configuredTranslationEndpoint(); }
   public static String configuredAMapWebKey() { return ClientConfig.configuredAMapWebKey(); }
   public static String configuredBaiduMapAk() { return ClientConfig.configuredBaiduMapAk(); }
   public static String configuredBaiduBaikeApiKey() { return ClientConfig.configuredBaiduBaikeApiKey(); }
   public static String configuredAtlasGatewayToken() { return ClientConfig.configuredAtlasGatewayToken(); }
   public static String configuredBaiduBaikeEndpoint() { return ClientConfig.configuredBaiduBaikeEndpoint(); }

   private static TellusMinimapSettings load() {
      JsonObject config = ClientConfig.readConfig();
      String providerId = stringValue(config, "provider", stringProperty("provider", MapTileProviders.DEFAULT.id()));
      MapTileProvider provider = MapTileProviders.byIdOrDefault(providerId);
      int width = intValue(config, "width", intProperty("width", 112, 64, 240), 64, 240);
      int height = intValue(config, "height", intProperty("height", 112, 64, 240), 64, 240);
      KnowledgePolicy policy = knowledgePolicyValue(config);
      return new TellusMinimapSettings(
         booleanValue(config, "enabled", booleanProperty("enabled", true)),
         width,
         height,
         intValue(config, "x_margin", intProperty("xMargin", 10, 0, 256), 0, 256),
         intValue(config, "y_margin", intProperty("yMargin", 10, 0, 256), 0, 256),
         intValue(config, "zoom", intProperty("zoom", 12, provider.minZoom(), provider.maxZoom()), provider.minZoom(), provider.maxZoom()),
         floatValue(config, "opacity", floatProperty("opacity", 0.94F, 0.50F, 1.0F), 0.50F, 1.0F),
         doubleValue(config, "world_scale", doubleProperty("worldScale", 30.0, 0.1, 100000.0), 0.1, 100000.0),
         enumValue(config, "anchor", enumProperty("anchor", Anchor.TOP_RIGHT)),
         enumValue(config, "theme", enumProperty("theme", Theme.DARK)),
         booleanValue(config, "show_compass", booleanProperty("showCompass", true)),
         booleanValue(config, "show_player_marker", booleanProperty("showPlayerMarker", true)),
         booleanValue(config, "show_location_label", booleanProperty("showLocationLabel", true)),
         booleanValue(config, "show_other_players", booleanProperty("showOtherPlayers", true)),
         booleanValue(config, "geocoding_enabled", booleanProperty("geocodingEnabled", true)),
         booleanValue(config, "encyclopedia_enabled", booleanProperty("encyclopediaEnabled", false)),
         policy,
         booleanValue(config, "arrival_preview_enabled", booleanProperty("arrivalPreviewEnabled", true)),
         booleanValue(config, "reduced_motion", booleanProperty("ui.reducedMotion", false)),
         intValue(config, "address_update_seconds", intProperty("addressUpdateSeconds", 15, 5, 3600), 5, 3600),
         doubleValue(config, "address_update_distance_meters", doubleProperty("addressUpdateDistanceMeters", 500.0, 25.0, 50000.0), 25.0, 50000.0),
         booleanValue(config, "overworld_only", booleanProperty("overworldOnly", true)),
         provider
      );
   }

   private static KnowledgePolicy knowledgePolicyValue(JsonObject config) {
      return KnowledgePolicy.valueOf(ClientConfig.configuredKnowledgePolicy(config).name());
   }

   public static synchronized void saveClientState(
      boolean enabled, int width, int height, int zoom, Anchor anchor, Theme theme,
      float opacity, boolean showCompass, boolean showLocationLabel, boolean showOtherPlayers,
      boolean geocodingEnabled, boolean encyclopediaEnabled, KnowledgePolicy knowledgePolicy,
      boolean arrivalPreviewEnabled, boolean reducedMotion
   ) {
      TellusMinimapSettings defaults = get();
      JsonObject root = ClientConfig.readConfig();
      root.addProperty("schema", 10);
      root.addProperty("enabled", enabled);
      root.addProperty("width", width);
      root.addProperty("height", height);
      root.addProperty("zoom", zoom);
      root.addProperty("anchor", anchor.name().toLowerCase(Locale.ROOT));
      root.addProperty("theme", theme.name().toLowerCase(Locale.ROOT));
      root.addProperty("opacity", opacity);
      root.addProperty("provider", com.yucareux.tellusminimap.client.map.ClientMapSourceState.selectedId());
      root.remove("shape");
      root.remove("map_product");
      root.addProperty("show_compass", showCompass);
      root.addProperty("show_player_marker", defaults.showPlayerMarker);
      root.addProperty("show_location_label", showLocationLabel);
      root.addProperty("show_other_players", showOtherPlayers);
      root.addProperty("geocoding_enabled", geocodingEnabled);
      root.addProperty("encyclopedia_enabled", encyclopediaEnabled);
      root.addProperty("knowledge_policy", (knowledgePolicy == null ? KnowledgePolicy.SMART : knowledgePolicy).name().toLowerCase(Locale.ROOT));
      root.remove("encyclopedia_source");
      root.addProperty("arrival_preview_enabled", arrivalPreviewEnabled);
      root.addProperty("reduced_motion", reducedMotion);
      root.addProperty("overworld_only", defaults.overworldOnly);
      root.remove("animation");
      try {
         ClientConfig.writeConfig(root);
      } catch (Exception error) {
         TellusMinimap.LOGGER.warn("Failed to save minimap settings {}", ClientConfig.configPath(), error);
      }
   }

   public static synchronized void saveProvider(String providerId) {
      ClientConfig.saveProvider(providerId);
   }

   /** Preferred overload for the application-level knowledge policy type. */
   public static synchronized void saveClientState(
      boolean enabled, int width, int height, int zoom, Anchor anchor, Theme theme,
      float opacity, boolean showCompass, boolean showLocationLabel, boolean showOtherPlayers,
      boolean geocodingEnabled, boolean encyclopediaEnabled,
      com.yucareux.tellusminimap.client.config.KnowledgePolicy knowledgePolicy,
      boolean arrivalPreviewEnabled, boolean reducedMotion
   ) {
      saveClientState(
         enabled, width, height, zoom, anchor, theme, opacity, showCompass, showLocationLabel,
         showOtherPlayers, geocodingEnabled, encyclopediaEnabled,
         KnowledgePolicy.valueOf((knowledgePolicy == null
            ? com.yucareux.tellusminimap.client.config.KnowledgePolicy.SMART : knowledgePolicy).name()),
         arrivalPreviewEnabled, reducedMotion
      );
   }

   public boolean enabled() { return this.enabled; }
   public int width() { return this.width; }
   public int height() { return this.height; }
   public int xMargin() { return this.xMargin; }
   public int yMargin() { return this.yMargin; }
   public Anchor anchor() { return this.anchor; }
   public int zoom() { return this.zoom; }
   public float opacity() { return this.opacity; }
   public double worldScale() { return this.worldScale; }
   public Theme theme() { return this.theme; }
   public boolean showCompass() { return this.showCompass; }
   public boolean showPlayerMarker() { return this.showPlayerMarker; }
   public boolean showLocationLabel() { return this.showLocationLabel; }
   public boolean showOtherPlayers() { return this.showOtherPlayers; }
   public boolean geocodingEnabled() { return this.geocodingEnabled; }
   public boolean encyclopediaEnabled() { return this.encyclopediaEnabled; }
   public KnowledgePolicy knowledgePolicy() { return this.knowledgePolicy; }
   public boolean arrivalPreviewEnabled() { return this.arrivalPreviewEnabled; }
   public boolean reducedMotion() { return this.reducedMotion; }
   public int addressUpdateSeconds() { return this.addressUpdateSeconds; }
   public double addressUpdateDistanceMeters() { return this.addressUpdateDistanceMeters; }
   public boolean overworldOnly() { return this.overworldOnly; }
   public MapTileProvider provider() { return this.provider; }

   private static boolean booleanProperty(String name, boolean fallback) {
      String value = System.getProperty(PREFIX + name);
      return value == null ? fallback : Boolean.parseBoolean(value.trim());
   }
   private static String stringProperty(String name, String fallback) {
      String value = System.getProperty(PREFIX + name);
      return value == null || value.isBlank() ? fallback : value.trim();
   }
   private static int intProperty(String name, int fallback, int min, int max) {
      try { return Mth.clamp(Integer.parseInt(System.getProperty(PREFIX + name, Integer.toString(fallback)).trim()), min, max); }
      catch (NumberFormatException ignored) { return Mth.clamp(fallback, min, max); }
   }
   private static float floatProperty(String name, float fallback, float min, float max) {
      try { return Mth.clamp(Float.parseFloat(System.getProperty(PREFIX + name, Float.toString(fallback)).trim()), min, max); }
      catch (NumberFormatException ignored) { return Mth.clamp(fallback, min, max); }
   }
   private static double doubleProperty(String name, double fallback, double min, double max) {
      try { return Mth.clamp(Double.parseDouble(System.getProperty(PREFIX + name, Double.toString(fallback)).trim()), min, max); }
      catch (NumberFormatException ignored) { return Mth.clamp(fallback, min, max); }
   }
   private static <T extends Enum<T>> T enumProperty(String name, T fallback) {
      String value = System.getProperty(PREFIX + name);
      if (value == null || value.isBlank()) return fallback;
      try { return Enum.valueOf(fallback.getDeclaringClass(), value.trim().toUpperCase(Locale.ROOT)); }
      catch (IllegalArgumentException ignored) { return fallback; }
   }
   private static boolean booleanValue(JsonObject root, String key, boolean fallback) {
      try { return root.has(key) ? root.get(key).getAsBoolean() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }
   private static String stringValue(JsonObject root, String key, String fallback) {
      try { return root.has(key) ? root.get(key).getAsString() : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }
   private static int intValue(JsonObject root, String key, int fallback, int min, int max) {
      try { return root.has(key) ? Mth.clamp(root.get(key).getAsInt(), min, max) : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }
   private static float floatValue(JsonObject root, String key, float fallback, float min, float max) {
      try { return root.has(key) ? Mth.clamp(root.get(key).getAsFloat(), min, max) : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }
   private static double doubleValue(JsonObject root, String key, double fallback, double min, double max) {
      try { return root.has(key) ? Mth.clamp(root.get(key).getAsDouble(), min, max) : fallback; }
      catch (RuntimeException ignored) { return fallback; }
   }
   private static <T extends Enum<T>> T enumValue(JsonObject root, String key, T fallback) {
      if (!root.has(key)) return fallback;
      try { return Enum.valueOf(fallback.getDeclaringClass(), root.get(key).getAsString().toUpperCase(Locale.ROOT)); }
      catch (RuntimeException ignored) { return fallback; }
   }

   public enum Anchor { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }
   public enum Theme { LIGHT, DARK, HIGH_CONTRAST, TRANSLUCENT }
   public enum KnowledgePolicy { SMART, LANGUAGE_FIRST, OPEN_DATA_FIRST, LOW_LATENCY }
}
