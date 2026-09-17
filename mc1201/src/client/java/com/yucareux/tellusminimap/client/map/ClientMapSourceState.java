package com.yucareux.tellusminimap.client.map;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceHealth;
import com.yucareux.tellusminimap.diagnostics.DataSourceHealthSnapshot;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import net.minecraft.network.chat.Component;

/**
 * Client-selected map source.
 *
 * <p>Map source selection is intentionally explicit. Legacy Auto mode switched between AMap and
 * OpenStreetMap according to the currently viewed Tellus coordinates, making source choice depend
 * on camera/player position. That behavior is not used. Existing {@code provider=auto} configs
 * migrate to the default manual provider.</p>
 */
public final class ClientMapSourceState {
   private static String selectedId = initialSelectedId();

   private ClientMapSourceState() {
   }

   public static MapTileProvider resolve() {
      MapTileProvider selected = selectedProvider();
      if (!selected.configured()) return MapTileProviders.DEFAULT;
      if (selected.id().equals(MapTileProviders.DEFAULT.id())) return selected;
      DataSourceHealthSnapshot health = health(selected);
      if (fallbackActive(health)) return MapTileProviders.DEFAULT;
      return selected;
   }

   public static MapTileProvider selectedProvider() {
      return MapTileProviders.byId(selectedId).orElse(MapTileProviders.DEFAULT);
   }

   public static DataSourceHealthSnapshot selectedHealth() {
      MapTileProvider selected = selectedProvider();
      if (!selected.configured()) {
         return new DataSourceHealthSnapshot(DataSourceHealth.AUTH_REQUIRED, null, Instant.now(), Instant.now(), 0, 0, "API key required");
      }
      return health(selected);
   }

   public static boolean fallbackActive() {
      return !resolve().id().equals(selectedProvider().id());
   }

   private static DataSourceHealthSnapshot health(MapTileProvider provider) {
      return DataSourceDiagnostics.get().health(DataSourceKind.MAP_TILES, provider.id() + ":");
   }

   private static boolean fallbackActive(DataSourceHealthSnapshot health) {
      if (health == null || health.lastEvent() == null) return false;
      DataSourceHealth state = health.health();
      if (state != DataSourceHealth.UNAVAILABLE && state != DataSourceHealth.RATE_LIMITED && state != DataSourceHealth.AUTH_REQUIRED) return false;
      // Retry the selected provider after a short cooldown so fallback never becomes sticky forever.
      return Duration.between(health.lastEvent(), Instant.now()).compareTo(Duration.ofSeconds(45L)) < 0;
   }

   public static String selectedId() {
      return selectedId;
   }

   public static void setSelectedId(String id) {
      String normalized = normalize(id);
      if (MapTileProviders.byId(normalized).filter(MapTileProvider::configured).isPresent()) {
         selectedId = normalized;
         ClientConfig.saveProvider(selectedId);
      }
   }

   public static Component displayName() {
      MapTileProvider selected = selectedProvider();
      MapTileProvider effective = resolve();
      if (!selected.id().equals(effective.id())) {
         return Component.translatable("gui.tellus_minimap.map.source.unavailable_fallback", selected.name(), effective.name());
      }
      return Component.literal(effective.name());
   }

   private static String initialSelectedId() {
      String value = System.getProperty("tellusminimap.map.provider");
      if (value == null || value.isBlank()) value = System.getProperty("tellusminimap.provider");
      if (value == null || value.isBlank()) value = ClientConfig.configuredProviderId();

      String normalized = normalize(value);
      return MapTileProviders.byId(normalized).isPresent() ? normalized : MapTileProviders.DEFAULT.id();
   }

   private static String normalize(String value) {
      if (value == null || value.isBlank()) {
         return MapTileProviders.DEFAULT.id();
      }

      String normalized = value.trim().toLowerCase(Locale.ROOT);
      // Legacy migration: Auto was a camera-position-dependent source selector.
      if ("auto".equals(normalized)) {
         return MapTileProviders.DEFAULT.id();
      }
      if ("amap_satellite".equals(normalized)) {
         return MapTileProviders.AMAP_SATELLITE.id();
      }

      return normalized;
   }
}
