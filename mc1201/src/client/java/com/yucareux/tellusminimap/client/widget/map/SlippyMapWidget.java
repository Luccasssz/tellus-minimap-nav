package com.yucareux.tellusminimap.client.widget.map;

import com.mojang.blaze3d.systems.RenderSystem;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.client.ui.DistanceFormatter;
import com.yucareux.tellusminimap.client.widget.map.component.MapComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

public class SlippyMapWidget extends AbstractWidget {
   private final SlippyMap map;
   private final List<MapComponent> components = new ArrayList<>();
   private boolean mouseDown;
   private boolean mouseDragged;
   private int dragButton = -1;
   private MapComponent capturedComponent;
   private int attributionBottomPadding;
   private int attributionRightPadding;
   private int scaleBarBottomPadding;
   private boolean showChrome = true;
   private RoadMapLayer roadLayer;

   public void enableRoadLayer() {
      roadLayer = new RoadMapLayer();
   }

   public static void drawRoadLayer(GuiGraphics graphics, SlippyMap map, RoadMapLayer layer, int scale, float opacity) {
      if (!com.yucareux.tellusminimap.common.road.ClientRoadTiles.available()) return;
      // GuiGraphics.fill otherwise flushes a separate GPU batch for every road segment.
      graphics.drawManaged(() -> layer.draw(map, scale, opacity, (x, y, dx, dy, color, width) -> {
         graphics.pose().pushPose();
         graphics.pose().translate(x, y, 0);
         graphics.pose().mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(dy, dx)));
         graphics.fill(0, -width / 2, (int)Math.ceil(Math.hypot(dx, dy)), (width + 1) / 2, color);
         graphics.pose().popPose();
      }));
   }

   public SlippyMapWidget(int x, int y, int width, int height) {
      this(x, y, width, height, null);
   }

   public SlippyMapWidget(int x, int y, int width, int height, MapTileProvider provider) {
      super(x, y, width, height, Component.empty());
      this.map = provider == null ? new SlippyMap(width, height) : new SlippyMap(width, height, provider);
   }

   public SlippyMap getMap() {
      return this.map;
   }

   /** Convert a WGS84 point to GUI coordinates using the exact transform used by map components. */
   public MapScreenPosition screenPosition(SlippyMapPoint point) {
      if (point == null) return new MapScreenPosition(this.getX(), this.getY(), false);
      int scale = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
      SlippyMapPoint providerPoint = this.map.toProviderPoint(point);
      int pixelX = this.map.nearestWrappedPixelX(providerPoint.getX(this.map.getCameraZoom())) - this.map.getCameraX();
      int pixelY = providerPoint.getY(this.map.getCameraZoom()) - this.map.getCameraY();
      int screenX = this.getX() + pixelX / scale;
      int screenY = this.getY() + pixelY / scale;
      boolean inside = screenX >= this.getX() + 4 && screenX <= this.getX() + this.width - 4
         && screenY >= this.getY() + 4 && screenY <= this.getY() + this.height - 4;
      return new MapScreenPosition(screenX, screenY, inside);
   }

   public int mapLeft() { return this.getX() + 4; }
   public int mapTop() { return this.getY() + 4; }
   public int mapRight() { return this.getX() + this.width - 4; }
   public int mapBottom() { return this.getY() + this.height - 4; }

   /** True while the pointer gesture is panning the map rather than moving a map component. */
   public boolean isDraggingMapView() {
      return this.mouseDown && this.mouseDragged && this.capturedComponent == null;
   }

   public record MapScreenPosition(int x, int y, boolean inside) {}

   public <T extends MapComponent> T addComponent(T component) {
      this.components.add(component);
      return component;
   }

   public void setAttributionBottomPadding(int padding) {
      this.attributionBottomPadding = Math.max(0, padding);
   }

   /** Reserve lower-right space when an inspector or contextual card occupies that map edge. */
   public void setAttributionRightPadding(int padding) {
      this.attributionRightPadding = Math.max(0, padding);
   }

   /** Reserve lower-left space for contextual map cards without moving the attribution. */
   public void setScaleBarBottomPadding(int padding) {
      this.scaleBarBottomPadding = Math.max(0, padding);
   }

   public int loadingTileCount() {
      return this.map.cacheStats().loadingTiles();
   }

   /** Hide full-map-only chrome when this widget is embedded as a minimap preview. */
   public void setShowChrome(boolean showChrome) {
      this.showChrome = showChrome;
   }

   protected void renderWidget( GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      this.map.update(delta);
      this.drawBackground(graphics);
      graphics.enableScissor(this.getX() + 4, this.getY() + 4, this.getX() + this.width - 4, this.getY() + this.height - 4);
      int cameraX = this.map.getCameraX();
      int cameraY = this.map.getCameraY();
      int cameraZoom = this.map.getCameraZoom();
      List<SlippyMapTilePos> tiles = this.map.getVisibleTiles();
      List<SlippyMapTilePos> cascadedTiles = this.map.cascadeTiles(tiles);

      SlippyMapTile.beginAdaptiveUploadFrame();
      graphics.pose().pushPose();
      graphics.pose().translate(this.getX(), this.getY(), 0.0F);
      int scaleFactor = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
      graphics.pose().scale(1.0F / scaleFactor, 1.0F / scaleFactor, 1.0F);
      RenderSystem.enableBlend();
      RenderSystem.defaultBlendFunc();
      try {
         for (SlippyMapTilePos pos : cascadedTiles) {
            SlippyMapTile tile = this.map.getTile(pos);
            this.renderTile(graphics, cameraX, cameraY, cameraZoom, pos, tile, delta);
         }
      } finally {
         RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
         RenderSystem.disableBlend();
         graphics.pose().popPose();
      }

      SlippyMapPoint mouse = this.getPointUnderMouse(mouseX, mouseY);
      graphics.pose().pushPose();
      graphics.pose().translate(this.getX(), this.getY(), 0.0F);

      if (this.roadLayer != null) drawRoadLayer(graphics, this.map, this.roadLayer, scaleFactor, 1.0F);
      for (MapComponent component : this.components) {
         component.onDrawMap(this.map, graphics, mouseX, mouseY, mouse);
      }

      graphics.pose().popPose();
      graphics.disableScissor();
      if (this.showChrome) {
         int maxX = this.getX() + this.width - 4 - this.attributionRightPadding;
         int maxY = this.getY() + this.height - 4 - this.attributionBottomPadding;
         String attribution = this.map.getProvider().attribution();
         if (!attribution.isBlank()) {
            // Keep required provider attribution continuously visible without turning the lower-right
            // corner into a large opaque badge. Scale only this legal/source line, never the map UI.
            int textWidth = Math.max(1, Minecraft.getInstance().font.width(attribution));
            int available = Math.max(80, maxX - this.getX() - 20);
            float scale = Math.max(0.62F, Math.min(0.78F, available / (float)textWidth));
            int renderedWidth = Math.round(textWidth * scale);
            int attributionOriginX = maxX - renderedWidth;
            int attributionOriginY = maxY - Math.max(7, Math.round(9 * scale));
            graphics.pose().pushPose();
            graphics.pose().translate(attributionOriginX, attributionOriginY, 0.0F);
            graphics.pose().scale(scale, scale, 1.0F);
            graphics.drawString(Minecraft.getInstance().font, attribution, 0, 0, 0xD8D1D7DE, true);
            graphics.pose().popPose();
         }
         this.renderChrome(graphics);
      }
   }

   private void renderChrome(GuiGraphics graphics) {
      int left = this.getX() + 10;
      int scaleY = this.getY() + this.height - this.scaleBarBottomPadding - 12;
      ScaleBar scaleBar = this.scaleBar();
      int scaleWidth = scaleBar.pixels();
      graphics.fill(left, scaleY, left + scaleWidth, scaleY + 1, 0xFFE7EBF0);
      graphics.fill(left, scaleY - 2, left + 1, scaleY + 3, 0xFFE7EBF0);
      graphics.fill(left + scaleWidth - 1, scaleY - 2, left + scaleWidth, scaleY + 3, 0xFFE7EBF0);
      graphics.drawString(Minecraft.getInstance().font, scaleBar.label(), left, scaleY - 10, 0xFFE7EBF0, true);
   }

   private ScaleBar scaleBar() {
      SlippyMapPoint center = this.map.getCenterWgs84();
      double latitude = Mth.clamp(center.getLatitude(), -85.05112878, 85.05112878);
      double worldPixels = 256.0 * Math.pow(2.0, this.map.getCameraZoom());
      double metersPerWorldPixel = 40075016.68557849 * Math.cos(Math.toRadians(latitude)) / worldPixels;
      double guiScale = Math.max(1.0, Minecraft.getInstance().getWindow().getGuiScale());
      double metersPerGuiPixel = Math.max(0.000001, metersPerWorldPixel * guiScale);
      double targetMeters = metersPerGuiPixel * 72.0;
      double magnitude = Math.pow(10.0, Math.floor(Math.log10(Math.max(targetMeters, 0.000001))));
      double normalized = targetMeters / magnitude;
      double nice = normalized >= 5.0 ? 5.0 : normalized >= 2.0 ? 2.0 : 1.0;
      double meters = nice * magnitude;
      int pixels = Mth.clamp((int)Math.round(meters / metersPerGuiPixel), 24, 96);
      String label = DistanceFormatter.formatScale(meters);
      return new ScaleBar(pixels, label);
   }

   private record ScaleBar(int pixels, String label) {}

   private void renderTile(GuiGraphics graphics, int cameraX, int cameraY, int cameraZoom, SlippyMapTilePos pos, SlippyMapTile image, float delta) {
      image.update(delta);
      ResourceLocation location = image.getLocation();
      if (location != null) {
         int deltaZoom = cameraZoom - pos.getZoom();
         double zoomScale = Math.pow(2.0, deltaZoom);
         int size = Mth.floor(256.0 * zoomScale);
         int renderX = (pos.getX() << deltaZoom) * 256 - cameraX;
         int renderY = (pos.getY() << deltaZoom) * 256 - cameraY;
         int textureSize = Math.max(256, size);
         float alpha = Mth.clamp(image.getTransition(), 0.0F, 1.0F);
         RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
         graphics.blit(Objects.requireNonNull(location, "tileLocation"), renderX, renderY, 0, 0.0F, 0.0F, size, size, textureSize, textureSize);
      }
   }

   private void drawBackground(GuiGraphics graphics) {
      graphics.fill(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xFF20252B);
   }

   public boolean mouseClicked(double mouseX, double mouseY, int button) {
      if (!this.isMouseOver(mouseX, mouseY) || button != 0) return false;

      this.mouseDown = true;
      this.mouseDragged = false;
      this.dragButton = button;
      SlippyMapPoint mouse = this.getPointUnderMouse(mouseX, mouseY);
      this.capturedComponent = null;
      for (MapComponent component : this.components) {
         if (component.onMouseClicked(this.map, mouse, button)) {
            this.capturedComponent = component;
            return true;
         }
      }
      return true;
   }

   public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
      if (!this.mouseDown || button != this.dragButton) return false;
      if (this.capturedComponent != null) {
         SlippyMapPoint mouse = this.getPointUnderMouse(mouseX, mouseY);
         if (this.capturedComponent.onMouseDragged(this.map, mouse, button)) {
            this.mouseDragged = true;
            return true;
         }
      }
      this.map.drag((int)(-dragX), (int)(-dragY));
      this.mouseDragged = true;
      return true;
   }

   public boolean mouseReleased(double mouseX, double mouseY, int button) {
      if (!this.mouseDown || button != this.dragButton) return false;
      boolean handled = false;
      boolean wasDragged = this.mouseDragged;
      if (this.capturedComponent != null) {
         SlippyMapPoint mouse = this.getPointUnderMouse(mouseX, mouseY);
         handled = this.capturedComponent.onMouseReleased(this.map, mouse, button);
      } else if (!wasDragged && this.isMouseOver(mouseX, mouseY)) {
         SlippyMapPoint mouse = this.getPointUnderMouse(mouseX, mouseY);
         for (MapComponent component : this.components) {
            if (component.onMouseReleased(this.map, mouse, button)) {
               handled = true;
               break;
            }
         }
      }
      this.mouseDown = false;
      this.mouseDragged = false;
      this.dragButton = -1;
      this.capturedComponent = null;
      // The map owns the complete press/drag/release gesture even when no component handled the
      // release, preventing the release from leaking into an overlapping screen control.
      return handled || wasDragged || button == 0;
   }

   /** Minecraft 1.20.1 scroll signature. */
   public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
      return this.handleMouseScrolled(mouseX, mouseY, amount);
   }

   /** Minecraft 1.21.1 scroll signature. Horizontal wheel input does not change map zoom. */
   public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
      return this.handleMouseScrolled(mouseX, mouseY, verticalAmount);
   }

   public boolean handleMouseScrolled(double mouseX, double mouseY, double verticalAmount) {
      if (!this.isMouseOver(mouseX, mouseY)) return false;
      int zoom = (int)Math.signum(verticalAmount);
      if (zoom != 0) {
         this.map.zoom(zoom, (int)(mouseX - this.getX()), (int)(mouseY - this.getY()));
      }
      return true;
   }

   public void close() {
      this.map.shutdown();
   }

   public void reloadFailedTiles() {
      this.map.reloadFailedTiles();
   }

   public int failedTileCount() {
      return this.map.failedTileCount();
   }

   public void cancelInteraction() {
      this.mouseDown = false;
      this.mouseDragged = false;
      this.dragButton = -1;
      this.capturedComponent = null;
   }

   private SlippyMapPoint getPointUnderMouse(double mouseX, double mouseY) {
      int scale = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
      int mapX = (int)((mouseX - this.getX()) * scale) + this.map.getCameraX();
      int mapY = (int)((mouseY - this.getY()) * scale) + this.map.getCameraY();
      return this.map.toWgs84Point(new SlippyMapPoint(mapX, mapY, this.map.getCameraZoom()));
   }

   protected void updateWidgetNarration(NarrationElementOutput narration) {
      SlippyMapPoint center = this.map.getCenterWgs84();
      narration.add(
         NarratedElementType.TITLE,
         Component.translatable(
            "gui.tellus_minimap.map.narration",
            this.map.getProvider().name(),
            this.map.getCameraZoom(),
            String.format(java.util.Locale.ROOT, "%.4f", center.getLatitude()),
            String.format(java.util.Locale.ROOT, "%.4f", center.getLongitude())
         )
      );
      narration.add(NarratedElementType.USAGE, Component.translatable("gui.tellus_minimap.map.narration.usage"));
   }
}
