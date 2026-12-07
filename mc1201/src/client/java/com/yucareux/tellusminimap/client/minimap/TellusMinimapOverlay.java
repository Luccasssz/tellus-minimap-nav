package com.yucareux.tellusminimap.client.minimap;

import com.mojang.blaze3d.systems.RenderSystem;
import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.player.ClientPlayerPositionState;
import com.yucareux.tellusminimap.client.geo.ClientLocationLabelManager;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import com.yucareux.tellusminimap.client.map.ClientMapSourceState;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.client.widget.map.RoadMapLayer;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapWidget;
import com.yucareux.tellusminimap.client.widget.map.SlippyMap;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapTile;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapTileCache;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapTilePos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import com.yucareux.tellusminimap.client.player.PlayerMarkerProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

public final class TellusMinimapOverlay {
   private static final int TILE_SIZE = 256;
   private static final int MAX_REMOTE_PLAYER_MARKERS = 512;
   private final TellusMinimapSettings settings;
   private RoadMapLayer roadLayer = new RoadMapLayer();
   private final PlayerMarkerRenderer markerRenderer = new PlayerMarkerRenderer();
   private final NavigationMarkerRenderer navigationMarkerRenderer = new NavigationMarkerRenderer();
   private final CompassRenderer compassRenderer = new CompassRenderer();
   private final LocationLabelRenderer locationLabelRenderer = new LocationLabelRenderer();
   private final LocationImageCardRenderer locationImageCardRenderer = new LocationImageCardRenderer();
   private final ClientLocationLabelManager locationLabelManager = new ClientLocationLabelManager();
   private final MinimapMotionController motion = new MinimapMotionController();
   private SlippyMap map;
   private int mapWidth;
   private int mapHeight;

   public TellusMinimapOverlay(TellusMinimapSettings settings) {
      this.settings = Objects.requireNonNull(settings, "settings");
   }

   public void render(GuiGraphics graphics, float tickDelta) {
      Minecraft minecraft = Minecraft.getInstance();
      LocalPlayer player = minecraft.player;
      if (player == null || minecraft.level == null || !ClientGeoState.isTellusWorld()) {
         this.releaseMap();
         return;
      }

      ClientGeoState.GeoPoint point = ClientGeoState.playerGeoPoint(player);
      if (this.settings.overworldOnly() && player.level().dimension() != Level.OVERWORLD) {
         this.locationLabelManager.suspend(point);
         this.releaseMap();
         return;
      }
      if (!ClientMinimapState.showLocationLabel() || !ClientMinimapState.geocodingEnabled()) {
         this.locationLabelManager.suspend(point);
      }

      boolean contextVisible = minecraft.screen == null && !minecraft.options.hideGui;
      boolean requestedVisible = contextVisible && ClientMinimapState.visible();
      MinimapBounds targetBounds = this.resolveTargetBounds(minecraft);
      MinimapBounds animatedBounds = this.motion.update(targetBounds, requestedVisible, tickDelta);
      if (!this.motion.visibleEnough()) {
         // Opening inventory/chat/settings only hides the HUD. Keep the SlippyMap lease and tile
         // requests alive so closing the GUI does not force a cold map rebuild.
         if (contextVisible) this.releaseMap();
         return;
      }

      MinimapBounds bounds = scaledBounds(animatedBounds, this.motion.scale());
      MapTileProvider provider = ClientMapSourceState.resolve();
      // The tile viewport must follow the actually rendered animated frame, not jump directly to
      // the final settings width/height. Otherwise the fixed-center player marker and map center
      // diverge during resize/fade scale animation even though the steady-state size is correct.
      this.ensureMap(provider, bounds.width(), bounds.height());
      if (!this.map.getProvider().equals(provider)) this.map.setProvider(provider);
      this.map.focusImmediate(point.latitude(), point.longitude(), ClientMinimapState.zoom());
      this.map.update(tickDelta);

      float alpha = this.motion.alpha() * ClientMinimapState.opacity();
      this.drawFrame(graphics, bounds, alpha);
      this.renderMap(graphics, bounds, tickDelta, alpha);
      this.drawBorder(graphics, bounds, alpha);
      float markerScale = markerScale(bounds);
      this.renderNavigationMarkers(graphics, bounds, alpha, tickDelta, markerScale);
      this.renderPlayers(graphics, minecraft, bounds, alpha, markerScale);
      if (ClientMinimapState.showCompass()) {
         this.compassRenderer.render(graphics, bounds, player.getYRot(), alpha);
      }
      this.renderAttribution(graphics, minecraft, bounds, provider, alpha);
      if (ClientMinimapState.showLocationLabel()) {
         AddressLabel label = this.locationLabelManager.updateAndGet(point, this.settings);
         this.locationLabelRenderer.render(graphics, bounds, label, alpha, tickDelta);
         if (ClientConfig.locationImageCardEnabled()) this.locationImageCardRenderer.render(graphics, bounds, label, point, alpha);
         else this.locationImageCardRenderer.hide();
      } else {
         this.locationLabelManager.suspend(point);
         this.locationImageCardRenderer.hide();
      }
   }

   public void shutdown() {
      this.locationLabelManager.clear();
      this.locationImageCardRenderer.close();
      this.releaseMap();
   }

   /** Release per-session map/network resources after leaving a server. */
   public void resetSession() {
      this.roadLayer = new RoadMapLayer();
      this.locationLabelManager.clear();
      this.locationImageCardRenderer.hide();
      this.releaseMap();
      this.motion.reset();
   }

   public void clearLocationLabel() { this.locationLabelManager.clear(); }

   private void createMap(int width, int height, MapTileProvider provider) {
      this.mapWidth = Math.max(1, width);
      this.mapHeight = Math.max(1, height);
      this.map = new SlippyMap(this.mapWidth, this.mapHeight, new SlippyMapTileCache(provider));
   }

   private void ensureMap(MapTileProvider desiredProvider, int viewportWidth, int viewportHeight) {
      int width = Math.max(1, viewportWidth);
      int height = Math.max(1, viewportHeight);
      if (this.map == null) {
         MapTileProvider provider = desiredProvider == null ? this.settings.provider() : desiredProvider;
         this.createMap(width, height, provider);
      } else if (width != this.mapWidth || height != this.mapHeight) {
         this.mapWidth = width;
         this.mapHeight = height;
         this.map.resizeViewport(this.mapWidth, this.mapHeight);
      }
   }

   private void releaseMap() {
      if (this.map != null) this.map.shutdown();
      this.map = null;
      this.mapWidth = 0;
      this.mapHeight = 0;
   }

   private MinimapBounds resolveTargetBounds(Minecraft minecraft) {
      int screenWidth = minecraft.getWindow().getGuiScaledWidth();
      int screenHeight = minecraft.getWindow().getGuiScaledHeight();
      int width = ClientMinimapState.width();
      int height = ClientMinimapState.height();
      TellusMinimapSettings.Anchor anchor = ClientMinimapState.anchor();
      int x = switch (anchor) {
         case TOP_LEFT, BOTTOM_LEFT -> this.settings.xMargin();
         case TOP_RIGHT, BOTTOM_RIGHT -> screenWidth - width - this.settings.xMargin();
      };
      int labelReserve = ClientMinimapState.showLocationLabel()
         ? LocationLabelRenderer.GAP + LocationLabelRenderer.BAR_HEIGHT + 5 : 0;
      int y = switch (anchor) {
         case TOP_LEFT, TOP_RIGHT -> this.settings.yMargin();
         case BOTTOM_LEFT, BOTTOM_RIGHT -> screenHeight - height - this.settings.yMargin() - labelReserve;
      };
      return new MinimapBounds(Math.max(0, x), Math.max(0, y), width, height);
   }

   private void renderMap(GuiGraphics graphics, MinimapBounds bounds, float tickDelta, float overlayAlpha) {
      graphics.enableScissor(bounds.x(), bounds.y(), bounds.right(), bounds.bottom());
      int cameraX = this.map.getCameraX();
      int cameraY = this.map.getCameraY();
      int cameraZoom = this.map.getCameraZoom();
      List<SlippyMapTilePos> visibleTiles = this.map.getVisibleTiles();
      List<SlippyMapTilePos> cascadedTiles = this.map.cascadeTiles(visibleTiles);
      SlippyMapTile.beginAdaptiveUploadFrame();
      graphics.pose().pushPose();
      graphics.pose().translate(bounds.x(), bounds.y(), 0.0F);
      int guiScale = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
      graphics.pose().scale(1.0F / guiScale, 1.0F / guiScale, 1.0F);
      RenderSystem.enableBlend();
      RenderSystem.defaultBlendFunc();
      try {
         for (SlippyMapTilePos pos : cascadedTiles) {
            this.renderTile(graphics, bounds, cameraX, cameraY, cameraZoom, pos, this.map.getTile(pos), tickDelta, overlayAlpha);
         }
      } finally {
         RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
         RenderSystem.disableBlend();
         graphics.pose().popPose();
      }
      graphics.pose().pushPose();
      try {
         graphics.pose().translate(bounds.x(), bounds.y(), 0.0F);
         SlippyMapWidget.drawRoadLayer(graphics, this.map, this.roadLayer, guiScale, overlayAlpha);
      } finally {
         graphics.pose().popPose();
         graphics.disableScissor();
      }
   }

   private void renderTile(
      GuiGraphics graphics, MinimapBounds bounds, int cameraX, int cameraY, int cameraZoom,
      SlippyMapTilePos pos, SlippyMapTile tile, float tickDelta, float overlayAlpha
   ) {
      if (tile == null) return;
      tile.update(tickDelta);
      ResourceLocation location = tile.getLocation();
      if (location == null) return;
      int deltaZoom = cameraZoom - pos.getZoom();
      double zoomScale = Math.pow(2.0, deltaZoom);
      int size = Mth.floor(TILE_SIZE * zoomScale);
      int renderX = (pos.getX() << deltaZoom) * TILE_SIZE - cameraX;
      int renderY = (pos.getY() << deltaZoom) * TILE_SIZE - cameraY;
      int textureSize = Math.max(TILE_SIZE, size);
      float tileAlpha = ClientMapAnimationState.tileFadeEnabled() ? Mth.clamp(tile.getTransition(), 0.0F, 1.0F) : 1.0F;
      RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, tileAlpha * overlayAlpha);
      graphics.blit(location, renderX, renderY, 0, 0.0F, 0.0F, size, size, textureSize, textureSize);
   }


   private void renderAttribution(
      GuiGraphics graphics, Minecraft minecraft, MinimapBounds bounds, MapTileProvider provider, float alpha
   ) {
      String attribution = provider.attribution();
      if (attribution == null || attribution.isBlank() || alpha <= 0.01F) return;
      int textWidth = minecraft.font.width(attribution);
      if (textWidth <= 0) return;

      float scale = Math.min(1.0F, Math.max(0.50F, (bounds.width() - 8.0F) / (textWidth + 6.0F)));
      int scaledWidth = Math.round((textWidth + 6) * scale);
      int scaledHeight = Math.round(11 * scale);
      int x = bounds.right() - scaledWidth - 2;
      int y = bounds.bottom() - scaledHeight - 2;
      graphics.fill(x, y, bounds.right() - 2, bounds.bottom() - 2, withOpacity(0xA0000000, alpha));

      graphics.pose().pushPose();
      graphics.pose().translate(x + 3, y + 2, 0.0F);
      graphics.pose().scale(scale, scale, 1.0F);
      graphics.drawString(minecraft.font, attribution, 0, 0, withOpacity(0xFFFFFFFF, alpha), false);
      graphics.pose().popPose();
   }

   private void renderNavigationMarkers(GuiGraphics graphics, MinimapBounds bounds, float alpha, float tickDelta, float markerScale) {
      ClientMapNavigationState.GeoMarker death = ClientMapNavigationState.deathMarker();
      if (death != null) {
         MarkerPlacement placement = this.markerPlacement(bounds, death.latitude(), death.longitude());
         this.navigationMarkerRenderer.render(graphics, death, placement.x(), placement.y(), placement.edge(), alpha, tickDelta, markerScale);
      }
      ClientMapNavigationState.GeoMarker target = ClientMapNavigationState.navigationTarget();
      if (target != null) {
         MarkerPlacement placement = this.markerPlacement(bounds, target.latitude(), target.longitude());
         this.navigationMarkerRenderer.render(graphics, target, placement.x(), placement.y(), placement.edge(), alpha, tickDelta, markerScale);
      }
   }

   private MarkerPlacement markerPlacement(MinimapBounds bounds, double latitude, double longitude) {
      int guiScale = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
      SlippyMapPoint providerPoint = this.map.toProviderPoint(new SlippyMapPoint(latitude, longitude));
      int wrappedX = this.map.nearestWrappedPixelX(providerPoint.getX(this.map.getCameraZoom()));
      int rawX = bounds.x() + (wrappedX - this.map.getCameraX()) / guiScale;
      int rawY = bounds.y() + (providerPoint.getY(this.map.getCameraZoom()) - this.map.getCameraY()) / guiScale;
      return clampMarker(bounds, rawX, rawY);
   }

   private void renderPlayers(GuiGraphics graphics, Minecraft minecraft, MinimapBounds bounds, float alpha, float markerScale) {
      if (!this.settings.showPlayerMarker() || minecraft.player == null) return;
      this.markerRenderer.beginFrame();
      RenderSystem.enableBlend();
      RenderSystem.defaultBlendFunc();
      try {
         if (ClientMinimapState.showOtherPlayers()) {
            ClientGeoState.GeoPoint center = ClientGeoState.playerGeoPoint(minecraft.player);
            for (PlayerMarkerProvider.PlayerMarker member : selectRemoteMarkers(
               ClientPlayerPositionState.markers(), center.latitude(), center.longitude()
            )) {
               MarkerPlacement placement = this.markerPlacement(bounds, member.latitude(), member.longitude());
               this.markerRenderer.renderRemote(
                  graphics, member.uuid(), member.name(), member.yaw(), placement.x(), placement.y(), placement.edge(), alpha, markerScale
               );
            }
         }
         this.markerRenderer.renderCenter(graphics, bounds, minecraft.player, alpha, markerScale);
      } finally {
         this.markerRenderer.endFrame();
         RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
         RenderSystem.disableBlend();
      }
   }

   /** Keep dense multiplayer/provider feeds bounded while retaining the geographically closest markers. */
   private static List<PlayerMarkerProvider.PlayerMarker> selectRemoteMarkers(
      List<PlayerMarkerProvider.PlayerMarker> markers, double centerLatitude, double centerLongitude
   ) {
      if (markers == null || markers.isEmpty()) return List.of();
      if (markers.size() <= MAX_REMOTE_PLAYER_MARKERS) return markers;
      PriorityQueue<RankedPlayerMarker> nearest = new PriorityQueue<>(
         MAX_REMOTE_PLAYER_MARKERS, Comparator.comparingDouble(RankedPlayerMarker::distanceSquared).reversed()
      );
      for (PlayerMarkerProvider.PlayerMarker marker : markers) {
         if (marker == null || marker.uuid() == null || !Double.isFinite(marker.latitude()) || !Double.isFinite(marker.longitude())) continue;
         RankedPlayerMarker ranked = new RankedPlayerMarker(marker, geographicDistanceSquared(
            centerLatitude, centerLongitude, marker.latitude(), marker.longitude()
         ));
         if (nearest.size() < MAX_REMOTE_PLAYER_MARKERS) {
            nearest.add(ranked);
         } else if (ranked.distanceSquared() < nearest.peek().distanceSquared()) {
            nearest.poll();
            nearest.add(ranked);
         }
      }
      List<RankedPlayerMarker> ordered = new ArrayList<>(nearest);
      ordered.sort(Comparator.comparingDouble(RankedPlayerMarker::distanceSquared));
      return ordered.stream().map(RankedPlayerMarker::marker).toList();
   }

   private static double geographicDistanceSquared(double lat1, double lon1, double lat2, double lon2) {
      double dLat = lat2 - lat1;
      double dLon = lon2 - lon1;
      while (dLon > 180.0) dLon -= 360.0;
      while (dLon < -180.0) dLon += 360.0;
      double cosLat = Math.cos(Math.toRadians((lat1 + lat2) * 0.5));
      double scaledLon = dLon * cosLat;
      return dLat * dLat + scaledLon * scaledLon;
   }

   private static MarkerPlacement clampMarker(MinimapBounds bounds, int rawX, int rawY) {
      int margin = Math.max(7, Math.round(9.0F * markerScale(bounds)));
      int x = Mth.clamp(rawX, bounds.x() + margin, bounds.right() - margin);
      int y = Mth.clamp(rawY, bounds.y() + margin, bounds.bottom() - margin);
      return new MarkerPlacement(x, y, x != rawX || y != rawY);
   }

   private void drawFrame(GuiGraphics graphics, MinimapBounds bounds, float alpha) {
      MinimapThemeColors colors = MinimapThemeColors.current();
      // One restrained shadow and one neutral frame keep the map separated from the game world
      // without turning the minimap into a stack of decorative boxes.
      graphics.fill(bounds.x() + 2, bounds.y() + 3, bounds.right() + 4, bounds.bottom() + 5,
         withOpacity(colors.shadow(), alpha * 0.34F));
      graphics.fill(bounds.x() - 2, bounds.y() - 2, bounds.right() + 2, bounds.bottom() + 2,
         withOpacity(colors.frame(), alpha * 0.92F));
   }

   private void drawBorder(GuiGraphics graphics, MinimapBounds bounds, float alpha) {
      MinimapThemeColors colors = MinimapThemeColors.current();
      graphics.renderOutline(bounds.x(), bounds.y(), bounds.width(), bounds.height(),
         withOpacity(colors.border(), alpha * 0.62F));
   }

   private static float markerScale(MinimapBounds bounds) {
      int size = Math.max(1, Math.min(bounds.width(), bounds.height()));
      return Mth.clamp(size / 112.0F, 0.42F, 1.15F);
   }

   private static MinimapBounds scaledBounds(MinimapBounds bounds, float scale) {
      int width = Math.max(1, Math.round(bounds.width() * scale));
      int height = Math.max(1, Math.round(bounds.height() * scale));
      return new MinimapBounds(bounds.centerX() - width / 2, bounds.centerY() - height / 2, width, height);
   }

   static int withOpacity(int argb, float opacity) {
      int sourceAlpha = argb >>> 24 & 255;
      int alpha = Mth.clamp(Math.round(sourceAlpha * Mth.clamp(opacity, 0.0F, 1.0F)), 0, 255);
      return argb & 0x00FFFFFF | alpha << 24;
   }

   private record RankedPlayerMarker(PlayerMarkerProvider.PlayerMarker marker, double distanceSquared) {}

   private record MarkerPlacement(int x, int y, boolean edge) {}

}
