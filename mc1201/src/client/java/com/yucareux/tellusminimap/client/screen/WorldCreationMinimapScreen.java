package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.compat.WorldCreationSpawnAdapter;
import com.yucareux.tellusminimap.client.map.ClientMapSourceState;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusMetrics;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.client.widget.map.PlaceSearchService;
import com.yucareux.tellusminimap.client.widget.map.PlaceSearchWidget;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapWidget;
import com.yucareux.tellusminimap.client.widget.map.component.MarkerMapComponent;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Tellus world-creation spawnpoint picker. Only map tiles and shared place search are network dependencies. */
public final class WorldCreationMinimapScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final int SEARCH_ZOOM = 12;
   private final WorldCreationSpawnAdapter target;
   private double selectedLatitude;
   private double selectedLongitude;
   private double viewLatitude;
   private double viewLongitude;
   private int selectedZoom = 4;
   private String searchText = "";
   private String statusKey = "";
   private SlippyMapWidget mapWidget;
   private MarkerMapComponent spawnMarker;
   private PlaceSearchWidget searchWidget;
   private TellusButton sourceButton;
   private TellusButton cancelButton;
   private TellusButton confirmButton;
   private TellusButton retryButton;

   public WorldCreationMinimapScreen(WorldCreationSpawnAdapter target) {
      super(Component.translatable("gui.tellus_minimap.world_creation.spawnpoint"));
      this.target = target;
      this.selectedLatitude = target.initialLatitude();
      this.selectedLongitude = target.initialLongitude();
      this.viewLatitude = this.selectedLatitude;
      this.viewLongitude = this.selectedLongitude;
   }

   @Override
   protected void init() {
      this.captureViewState();
      if (this.mapWidget != null) this.mapWidget.close();
      if (this.searchWidget != null) this.searchWidget.close();

      this.mapWidget = new SlippyMapWidget(0, 0, Math.max(1, this.width), Math.max(1, this.height), ClientMapSourceState.resolve());
      this.mapWidget.setAttributionBottomPadding(42);
      this.mapWidget.setScaleBarBottomPadding(42);
      this.spawnMarker = new MarkerMapComponent(new SlippyMapPoint(this.selectedLatitude, this.selectedLongitude))
         .allowMovement()
         .onMove(point -> {
            this.selectedLatitude = point.getLatitude();
            this.selectedLongitude = point.getLongitude();
            this.statusKey = "";
         });
      this.mapWidget.addComponent(this.spawnMarker);
      this.mapWidget.getMap().focus(this.viewLatitude, this.viewLongitude, this.selectedZoom);

      int edge = TellusMetrics.SPACE_5;
      int gap = TellusMetrics.SPACE_3;
      int sourceWidth = Math.min(138, Math.max(102, this.width / 5));
      int availableSearch = Math.max(96, this.width - edge * 2 - sourceWidth - gap);
      int searchWidth = Mth.clamp(availableSearch, Math.min(TellusMetrics.SEARCH_MIN_WIDTH, availableSearch), TellusMetrics.SEARCH_MAX_WIDTH);
      this.searchWidget = new PlaceSearchWidget(edge, edge, searchWidth, TellusMetrics.SEARCH_HEIGHT, new PlaceSearchService(), this::handleSearch);
      if (!this.searchText.isBlank()) this.searchWidget.setValue(this.searchText);
      this.sourceButton = TellusButton.surface(edge + searchWidth + gap, edge, sourceWidth, TellusMetrics.SEARCH_HEIGHT, this.sourceLabel(), b -> this.openSourcePicker());

      this.addRenderableOnly(this.mapWidget);
      this.addRenderableWidget(this.searchWidget);
      this.addRenderableWidget(this.sourceButton);
      this.addWidget(this.mapWidget);

      int actionWidth = Math.min(132, Math.max(104, (this.width - 42) / 2));
      int actionY = this.height - 31;
      int total = actionWidth * 2 + gap;
      int actionX = this.width / 2 - total / 2;
      this.cancelButton = this.addRenderableWidget(TellusButton.ghost(actionX, actionY, actionWidth, 22, CommonComponents.GUI_CANCEL, b -> this.onClose()));
      this.confirmButton = this.addRenderableWidget(TellusButton.primary(actionX + actionWidth + gap, actionY, actionWidth, 22,
         Component.translatable("gui.tellus_minimap.world_creation.set_spawn"), b -> this.confirm()));
      this.retryButton = this.addRenderableWidget(TellusButton.ghost(
         this.width / 2 - 34, Math.max(48, this.height - 54), 68, 18,
         Component.translatable("gui.tellus_minimap.map.retry"), b -> this.retryMapTiles()
      ));
      this.retryButton.visible = false;
      this.setInitialFocus(this.searchWidget);
   }

   @Override
   public void tick() {
      super.tick();
      if (this.searchWidget != null) {
         this.searchWidget.tick();
         this.searchText = this.searchWidget.getValue();
      }
      if (this.mapWidget != null) {
         this.selectedZoom = this.mapWidget.getMap().getCameraZoom();
         SlippyMapPoint center = this.mapWidget.getMap().getCenterWgs84();
         if (Double.isFinite(center.getLatitude()) && Double.isFinite(center.getLongitude())) {
            this.viewLatitude = center.getLatitude();
            this.viewLongitude = center.getLongitude();
         }
      }
      if (this.sourceButton != null) this.sourceButton.setMessage(this.sourceLabel());
      if (this.retryButton != null && this.mapWidget != null) {
         this.retryButton.visible = this.mapWidget.loadingTileCount() == 0 && this.mapWidget.failedTileCount() > 0;
      }
   }

   @Override
   public boolean mouseClicked(double mouseX, double mouseY, int button) {
      // The map is a full-screen child and otherwise consumes clicks before the footer actions.
      if (this.cancelButton != null && this.cancelButton.mouseClicked(mouseX, mouseY, button)) return true;
      if (this.confirmButton != null && this.confirmButton.mouseClicked(mouseX, mouseY, button)) return true;
      if (this.retryButton != null && this.retryButton.visible && this.retryButton.mouseClicked(mouseX, mouseY, button)) return true;
      if (this.sourceButton != null && this.sourceButton.mouseClicked(mouseX, mouseY, button)) return true;
      if (this.searchWidget != null && this.searchWidget.isMouseOver(mouseX, mouseY)) {
         this.setFocused(this.searchWidget);
         this.searchWidget.setFocused(true);
         return this.searchWidget.mouseClicked(mouseX, mouseY, button);
      }
      if (this.searchWidget != null && this.searchWidget.isFocused()) {
         this.searchWidget.setFocused(false);
         this.setFocused(null);
      }
      return super.mouseClicked(mouseX, mouseY, button);
   }

   private void handleSearch(double latitude, double longitude, String preferredTitle) {
      this.selectedLatitude = latitude;
      this.selectedLongitude = longitude;
      this.viewLatitude = latitude;
      this.viewLongitude = longitude;
      this.selectedZoom = SEARCH_ZOOM;
      this.statusKey = "";
      if (this.spawnMarker != null) this.spawnMarker.moveMarker(latitude, longitude);
      if (this.mapWidget != null) this.mapWidget.getMap().focus(latitude, longitude, SEARCH_ZOOM);
   }

   private void openSourcePicker() {
      this.captureViewState();
      if (this.minecraft != null) this.minecraft.setScreen(new MapSourcePickerScreen(this));
   }

   private Component sourceLabel() {
      return Component.translatable("gui.tellus_minimap.map.source", ClientMapSourceState.displayName());
   }

   private void confirm() {
      if (this.spawnMarker != null && this.spawnMarker.getMarker() != null) {
         this.selectedLatitude = this.spawnMarker.getMarker().getLatitude();
         this.selectedLongitude = this.spawnMarker.getMarker().getLongitude();
      }
      if (!this.target.supported() || !this.target.apply(this.selectedLatitude, this.selectedLongitude)) {
         this.statusKey = "gui.tellus_minimap.world_creation.save_failed";
         return;
      }
      this.statusKey = "";
      if (this.minecraft != null) this.minecraft.setScreen(this.target.parentScreen());
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.fillBackground(graphics, this.width, this.height);
      super.render(graphics, mouseX, mouseY, delta);
      this.renderCoordinates(graphics);
      this.renderMapStatus(graphics);
      // Search remains topmost when its popup expands over map chrome.
      if (this.searchWidget != null) this.searchWidget.render(graphics, mouseX, mouseY, delta);
      if (this.sourceButton != null) this.sourceButton.render(graphics, mouseX, mouseY, delta);
   }

   private void renderCoordinates(GuiGraphics graphics) {
      String coordinates = String.format(java.util.Locale.ROOT, "%.5f, %.5f", this.selectedLatitude, this.selectedLongitude);
      int textWidth = this.font.width(coordinates);
      int x = 12;
      int y = this.height - 27;
      TellusUi.roundedRect(graphics, x - 5, y - 4, textWidth + 10, 16, 2, 0xC814171B);
      graphics.drawString(this.font, coordinates, x, y, TellusUi.SECONDARY, false);
   }

   private void renderMapStatus(GuiGraphics graphics) {
      Component message = null;
      int color = TellusUi.SECONDARY;
      boolean loading = this.mapWidget != null && this.mapWidget.loadingTileCount() > 0;
      boolean failed = this.mapWidget != null && !loading && this.mapWidget.failedTileCount() > 0;
      if (!this.statusKey.isBlank()) {
         message = Component.translatable(this.statusKey);
         color = TellusUi.ERROR;
      } else if (loading) {
         message = Component.translatable("gui.tellus_minimap.map.loading_tiles");
      } else if (failed) {
         message = Component.translatable("gui.tellus_minimap.map.load_failed");
      }
      if (message == null) return;
      int textWidth = this.font.width(message);
      int width = textWidth + (loading ? 28 : 18);
      int x = Math.max(8, (this.width - width) / 2);
      int y = Math.max(48, this.height - (failed ? 76 : 56));
      TellusUi.elevatedCard(graphics, x, y, width, 19, TellusUi.PANEL_GLASS, 1.0F);
      int textX = x + 9;
      if (loading) {
         TellusUi.spinner(graphics, x + 10, y + 9, 3, TellusUi.SECONDARY, 1.0F);
         textX = x + 20;
      }
      graphics.drawString(this.font, message, textX, y + 6, color, false);
   }

   private void retryMapTiles() {
      if (this.mapWidget == null) return;
      this.statusKey = "";
      this.mapWidget.reloadFailedTiles();
      if (this.retryButton != null) this.retryButton.visible = false;
   }

   private void captureViewState() {
      if (this.searchWidget != null) this.searchText = this.searchWidget.getValue();
      if (this.mapWidget == null) return;
      this.selectedZoom = this.mapWidget.getMap().getCameraZoom();
      SlippyMapPoint center = this.mapWidget.getMap().getCenterWgs84();
      if (Double.isFinite(center.getLatitude()) && Double.isFinite(center.getLongitude())) {
         this.viewLatitude = center.getLatitude();
         this.viewLongitude = center.getLongitude();
      }
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.target.parentScreen());
   }

   @Override
   public void removed() {
      this.captureViewState();
      if (this.mapWidget != null) this.mapWidget.close();
      if (this.searchWidget != null) this.searchWidget.close();
      this.mapWidget = null;
      this.searchWidget = null;
      super.removed();
   }
}
