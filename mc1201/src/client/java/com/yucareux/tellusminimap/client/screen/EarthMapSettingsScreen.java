package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.map.ClientMapSourceState;
import com.yucareux.tellusminimap.client.minimap.ClientMinimapState;
import com.yucareux.tellusminimap.client.minimap.MinimapThemeColors;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusMetrics;
import com.yucareux.tellusminimap.client.ui.TellusToggleButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapWidget;
import com.yucareux.tellusminimap.client.widget.map.component.PlayerPositionMapComponent;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * Phase49 settings workspace.
 *
 * <p>The old screen used one hard-coded 372px virtual column; adding the Advanced row at y=360 with
 * a 30px row made the bottom structurally unreachable on short screens. This version uses real
 * categories and derives scroll bounds from the selected category, so adding a row cannot hide the
 * footer or silently truncate content.</p>
 */
public final class EarthMapSettingsScreen extends Screen {
   private static final int ROW_H = 30;
   private static final int HEADER_H = 28;
   private static final int FOOTER_H = 26;
   private static final int NAV_W = 112;

   private final Screen parent;
   private Category category = Category.MINIMAP;
   private int panelX, panelY, panelWidth, panelHeight;
   private int contentX, contentTop, contentBottom, contentWidth;
   private int controlsWidth;
   private int scroll, maxScroll;
   private boolean compactNav;
   private boolean previewVisible;
   private SlippyMapWidget livePreviewMap;
   private PlayerPositionMapComponent livePreviewPlayer;

   public EarthMapSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.map.settings"));
      this.parent = parent;
   }

   @Override
   protected void init() {
      this.closeLivePreview();
      this.panelWidth = Math.min(720, Math.max(80, this.width - 8));
      this.panelHeight = Math.min(446, Math.max(72, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compactNav = this.panelWidth < 560;
      int navHeight = this.compactNav ? 22 : 0;
      this.contentX = this.panelX + (this.compactNav ? 12 : NAV_W + 16);
      this.contentTop = this.panelY + HEADER_H + navHeight;
      this.contentBottom = this.panelY + this.panelHeight - FOOTER_H;
      this.contentWidth = this.panelX + this.panelWidth - 14 - this.contentX;
      this.previewVisible = this.category == Category.MINIMAP && !this.compactNav && this.contentWidth >= 470;
      this.controlsWidth = this.previewVisible ? Math.max(250, this.contentWidth - 205) : this.contentWidth;
      this.recalculateScroll();
      this.initLivePreview();
      this.rebuildButtons();
   }

   private void recalculateScroll() {
      int viewport = Math.max(1, this.contentBottom - this.contentTop);
      this.maxScroll = Math.max(0, this.category.contentHeight() - viewport);
      this.scroll = Mth.clamp(this.scroll, 0, this.maxScroll);
   }

   private void select(Category next) {
      if (next == null || next == this.category) return;
      this.category = next;
      this.scroll = 0;
      this.init();
   }

   private void rebuildButtons() {
      this.clearWidgets();
      this.addNavigation();
      switch (this.category) {
         case MINIMAP -> this.addMinimapControls();
         case DISPLAY -> this.addDisplayControls();
         case DATA -> this.addDataControls();
         case EXPERT -> this.addExpertControls();
      }
      int doneW = Math.min(180, this.panelWidth - 36);
      this.addRenderableWidget(TellusButton.primary(
         this.width / 2 - doneW / 2, this.panelY + this.panelHeight - 21, doneW, 17,
         Component.translatable("gui.done"), b -> this.onClose()
      ));
   }

   private void addNavigation() {
      int gap = 4;
      if (this.compactNav) {
         int available = Math.max(40, this.panelWidth - 24 - gap * 3);
         int width = Math.max(10, available / 4);
         int x = this.panelX + 12;
         int y = this.panelY + HEADER_H;
         for (Category value : Category.values()) {
            TellusButton button = new TellusButton(x, y, width, 18, Component.translatable(value.key), b -> this.select(value),
               value == this.category ? TellusButton.Style.PRIMARY : TellusButton.Style.GHOST);
            this.addRenderableWidget(button);
            x += width + gap;
         }
      } else {
         int x = this.panelX + 12;
         int y = this.panelY + HEADER_H + 4;
         int width = NAV_W - 20;
         for (Category value : Category.values()) {
            TellusButton button = new TellusButton(x, y, width, 24, Component.translatable(value.key), b -> this.select(value),
               value == this.category ? TellusButton.Style.PRIMARY : TellusButton.Style.GHOST);
            this.addRenderableWidget(button);
            y += 30;
         }
      }
   }

   private void addMinimapControls() {
      int right = this.contentX + this.controlsWidth;
      int valueW = Math.min(126, Math.max(92, this.controlsWidth / 3));
      int valueX = right - valueW;
      this.addToggle(0, right - 42, Component.translatable("gui.tellus_minimap.settings.minimap"), ClientMinimapState::visible, b -> {
         ClientMinimapState.toggleVisible(); this.refreshContent();
      });
      this.addValueButton(ROW_H, valueX, valueW, Component.translatable(ClientMinimapState.anchorTranslationKey()), b -> {
         ClientMinimapState.cycleAnchor(); this.refreshContent();
      });
      this.addSizeButtons(ROW_H * 2, valueX, valueW);
      this.addValueButton(ROW_H * 3, valueX, valueW, Component.literal(Math.round(ClientMinimapState.opacity() * 100.0F) + "%"), b -> {
         ClientMinimapState.cycleOpacity(); this.refreshContent();
      });
   }

   private void addDisplayControls() {
      int right = this.contentX + this.controlsWidth;
      int valueW = Math.min(126, Math.max(92, this.controlsWidth / 3));
      int valueX = right - valueW;
      this.addValueButton(0, valueX, valueW, Component.translatable(ClientMinimapState.themeTranslationKey()), b -> {
         ClientMinimapState.cycleTheme(); this.refreshContent();
      });
      this.addToggle(ROW_H, right - 42, Component.translatable("gui.tellus_minimap.settings.compass"), ClientMinimapState::showCompass, b -> {
         ClientMinimapState.toggleCompass(); this.refreshContent();
      });
      this.addToggle(ROW_H * 2, right - 42, Component.translatable("gui.tellus_minimap.settings.place_name"), ClientMinimapState::showLocationLabel, b -> {
         ClientMinimapState.toggleLocationLabel(); this.refreshContent();
      }, "gui.tellus_minimap.settings.tip.place_name");
      this.addToggle(ROW_H * 3, right - 42, Component.translatable("gui.tellus_minimap.settings.other_players"), ClientMinimapState::showOtherPlayers, b -> {
         ClientMinimapState.toggleOtherPlayers(); this.refreshContent();
      }, "gui.tellus_minimap.settings.tip.other_players");
      this.addToggle(ROW_H * 4, right - 42, Component.translatable("gui.tellus_minimap.settings.encyclopedia"), ClientMinimapState::encyclopediaEnabled, b -> {
         ClientMinimapState.toggleEncyclopedia(); this.refreshContent();
      }, "gui.tellus_minimap.settings.tip.encyclopedia");
      this.addToggle(ROW_H * 5, right - 42, Component.translatable("gui.tellus_minimap.settings.location_image_card"),
         ClientConfig::locationImageCardEnabled, b -> {
            ClientConfig.saveLocationImageCardEnabled(!ClientConfig.locationImageCardEnabled()); this.refreshContent();
         }, "gui.tellus_minimap.settings.tip.location_image_card");
      this.addToggle(ROW_H * 6, right - 42, Component.translatable("gui.tellus_minimap.settings.map_knowledge_card"),
         ClientConfig::mapKnowledgeCardEnabled, b -> {
            ClientConfig.saveMapKnowledgeCardEnabled(!ClientConfig.mapKnowledgeCardEnabled()); this.refreshContent();
         }, "gui.tellus_minimap.settings.tip.map_knowledge_card");
      this.addToggle(ROW_H * 7, right - 42, Component.translatable("gui.tellus_minimap.settings.reduced_motion"), ClientMinimapState::reducedMotion, b -> {
         ClientMinimapState.toggleReducedMotion(); this.refreshContent();
      }, "gui.tellus_minimap.settings.tip.reduced_motion");
      this.addValueButton(ROW_H * 8, valueX, valueW, Component.translatable(ClientConfig.configuredDistanceUnit().translationKey()), b -> {
         ClientConfig.saveDistanceUnit(ClientConfig.configuredDistanceUnit().next()); this.refreshContent();
      });
   }

   private void addDataControls() {
      int x = this.contentX + this.contentWidth - 102;
      this.addArrow(0, x, 92, () -> new QuickDataSetupScreen(this));
      this.addArrow(ROW_H, x, 92, () -> new MapSourcePickerScreen(this));
      this.addArrow(ROW_H * 2, x, 92, () -> new GeocodingSourceSettingsScreen(this));
      this.addArrow(ROW_H * 3, x, 92, () -> new KnowledgeSourceSettingsScreen(this));
      this.addArrow(ROW_H * 4, x, 92, () -> new CacheManagerScreen(this));
   }

   private void addExpertControls() {
      int x = this.contentX + this.contentWidth - 102;
      this.addArrow(0, x, 92, () -> new DataDiagnosticsScreen(this));
      this.addArrow(ROW_H, x, 92, () -> new AdvancedSettingsScreen(this));
   }

   private void addToggle(int virtualY, int x, Component label, java.util.function.BooleanSupplier state, Button.OnPress press) {
      int y = this.rowY(virtualY);
      if (!this.rowVisible(y)) return;
      this.addRenderableWidget(new TellusToggleButton(x, y + 8, 42, 18, label, state, press));
   }

   private void addToggle(int virtualY, int x, Component label, java.util.function.BooleanSupplier state, Button.OnPress press, String tooltipKey) {
      int y = this.rowY(virtualY);
      if (!this.rowVisible(y)) return;
      this.addRenderableWidget(new TellusToggleButton(x, y + 8, 42, 18, label, state, press)
         .withTooltip(Component.translatable(tooltipKey)));
   }

   private void addValueButton(int virtualY, int x, int width, Component value, Button.OnPress press) {
      int y = this.rowY(virtualY);
      if (!this.rowVisible(y)) return;
      this.addRenderableWidget(TellusButton.surface(x, y + 6, width, 22, value, press));
   }

   private void addSizeButtons(int virtualY, int x, int width) {
      int y = this.rowY(virtualY);
      if (!this.rowVisible(y)) return;
      int buttonW = 24;
      this.addRenderableWidget(new TellusButton(x, y + 6, buttonW, 22, Component.translatable("gui.tellus_minimap.map.minimap.size_minus"), b -> {
         ClientMinimapState.resize(-1); this.refreshContent();
      }, TellusButton.Style.SURFACE, TellusIcons.Glyph.MINUS));
      this.addRenderableWidget(new TellusButton(x + width - buttonW, y + 6, buttonW, 22, Component.translatable("gui.tellus_minimap.map.minimap.size_plus"), b -> {
         ClientMinimapState.resize(1); this.refreshContent();
      }, TellusButton.Style.SURFACE, TellusIcons.Glyph.PLUS));
   }

   private void addArrow(int virtualY, int x, int width, Supplier<Screen> destination) {
      int y = this.rowY(virtualY);
      if (!this.rowVisible(y)) return;
      this.addRenderableWidget(new TellusButton(x, y + 6, width, 22, Component.translatable("gui.tellus_minimap.settings.open"), b -> {
         if (this.minecraft != null) this.minecraft.setScreen(destination.get());
      }, TellusButton.Style.SURFACE, TellusIcons.Glyph.CHEVRON_RIGHT));
   }

   private int rowY(int virtualY) { return this.contentTop + virtualY - this.scroll; }
   private boolean rowVisible(int y) { return y + ROW_H > this.contentTop && y < this.contentBottom; }
   private void refreshContent() { this.rebuildButtons(); }

   @Override
   public void tick() {
      super.tick();
      this.updateLivePreview();
   }

   private void initLivePreview() {
      if (!this.previewVisible || this.minecraft == null || this.minecraft.player == null || !ClientGeoState.isTellusWorld()) return;
      PreviewRect rect = this.previewRect();
      if (rect == null) return;
      this.livePreviewMap = new SlippyMapWidget(rect.x(), rect.y(), rect.size(), rect.size(), ClientMapSourceState.resolve());
      this.livePreviewMap.setShowChrome(false);
      ClientGeoState.GeoPoint point = ClientGeoState.playerGeoPoint(this.minecraft.player);
      this.livePreviewMap.getMap().focusImmediate(point.latitude(), point.longitude(), ClientMinimapState.zoom());
      this.livePreviewPlayer = new PlayerPositionMapComponent(new SlippyMapPoint(point.latitude(), point.longitude()));
      this.livePreviewMap.addComponent(this.livePreviewPlayer);
   }

   private void updateLivePreview() {
      if (this.livePreviewMap == null || this.minecraft == null || this.minecraft.player == null || !ClientGeoState.isTellusWorld()) return;
      ClientGeoState.GeoPoint point = ClientGeoState.playerGeoPoint(this.minecraft.player);
      this.livePreviewMap.getMap().setProvider(ClientMapSourceState.resolve());
      this.livePreviewMap.getMap().focusImmediate(point.latitude(), point.longitude(), ClientMinimapState.zoom());
      if (this.livePreviewPlayer != null) this.livePreviewPlayer.move(point.latitude(), point.longitude());
   }

   private PreviewRect previewRect() {
      if (!this.previewVisible) return null;
      int x = this.contentX + this.controlsWidth + 18;
      int width = this.contentWidth - this.controlsWidth - 20;
      int height = Math.min(200, this.contentBottom - this.contentTop - 32);
      if (width < 96 || height < 96) return null;
      int size = Math.min(Math.min(width, height), 170);
      int px = x + (width - size) / 2;
      int py = this.contentTop + 27;
      return new PreviewRect(px, py, size);
   }

   private void closeLivePreview() {
      if (this.livePreviewMap != null) this.livePreviewMap.close();
      this.livePreviewMap = null;
      this.livePreviewPlayer = null;
   }

   private record PreviewRect(int x, int y, int size) {}

   /** Minecraft 1.20.1 scroll signature. */
   public boolean mouseScrolled(double mouseX, double mouseY, double amount) { return this.handleScroll(mouseX, mouseY, amount); }
   /** Minecraft 1.21.1 scroll signature. */
   public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) { return this.handleScroll(mouseX, mouseY, verticalAmount); }

   private boolean handleScroll(double mouseX, double mouseY, double amount) {
      if (this.maxScroll <= 0 || mouseX < this.contentX || mouseX > this.contentX + this.contentWidth
         || mouseY < this.contentTop || mouseY > this.contentBottom) return false;
      int next = Mth.clamp(this.scroll - (int)Math.signum(amount) * ROW_H, 0, this.maxScroll);
      if (next == this.scroll) return false;
      this.scroll = next;
      this.rebuildButtons();
      return true;
   }

   // Screen.render calls this after our labels on 1.21.1. Keep foreground text sharp.
   public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      graphics.drawString(this.font, this.title, this.panelX + 10, this.panelY + 9, TellusUi.TEXT, false);
      if (!this.compactNav) {
         graphics.fill(this.panelX + NAV_W + 2, this.panelY + 10, this.panelX + NAV_W + 3, this.panelY + this.panelHeight - FOOTER_H - 4, TellusUi.DIVIDER);
      }

      graphics.enableScissor(this.contentX, this.contentTop, this.contentX + this.contentWidth, this.contentBottom);
      switch (this.category) {
         case MINIMAP -> this.renderMinimapRows(graphics);
         case DISPLAY -> this.renderDisplayRows(graphics);
         case DATA -> this.renderDataRows(graphics);
         case EXPERT -> this.renderExpertRows(graphics);
      }
      graphics.disableScissor();
      super.render(graphics, mouseX, mouseY, delta);
   }

   private void renderMinimapRows(GuiGraphics graphics) {
      this.row(graphics, 0, Component.translatable("gui.tellus_minimap.settings.minimap"));
      this.row(graphics, ROW_H, Component.translatable("gui.tellus_minimap.settings.position"));
      this.renderRowWithCenterValue(graphics, ROW_H * 2, Component.translatable("gui.tellus_minimap.settings.size"), ClientMinimapState.sizeLabel());
      this.row(graphics, ROW_H * 3, Component.translatable("gui.tellus_minimap.settings.opacity"));
      if (this.previewVisible) {
         int px = this.contentX + this.controlsWidth + 18;
         int pw = this.contentWidth - this.controlsWidth - 20;
         this.renderPreview(graphics, px, this.contentTop + 22, pw, Math.min(200, this.contentBottom - this.contentTop - 32));
      }
   }

   private void renderDisplayRows(GuiGraphics graphics) {
      this.row(graphics, 0, Component.translatable("gui.tellus_minimap.settings.theme"));
      this.row(graphics, ROW_H, Component.translatable("gui.tellus_minimap.settings.compass"));
      this.row(graphics, ROW_H * 2, Component.translatable("gui.tellus_minimap.settings.place_name"));
      this.row(graphics, ROW_H * 3, Component.translatable("gui.tellus_minimap.settings.other_players"));
      this.row(graphics, ROW_H * 4, Component.translatable("gui.tellus_minimap.settings.encyclopedia"));
      this.row(graphics, ROW_H * 5, Component.translatable("gui.tellus_minimap.settings.location_image_card"));
      this.row(graphics, ROW_H * 6, Component.translatable("gui.tellus_minimap.settings.map_knowledge_card"));
      this.row(graphics, ROW_H * 7, Component.translatable("gui.tellus_minimap.settings.reduced_motion"));
      this.row(graphics, ROW_H * 8, Component.translatable("gui.tellus_minimap.settings.distance_unit"));
   }

   private void renderDataRows(GuiGraphics graphics) {
      this.row(graphics, 0, Component.translatable("gui.tellus_minimap.quick_setup.entry"), Component.translatable("gui.tellus_minimap.quick_setup.entry_note"));
      this.row(graphics, ROW_H, Component.translatable("gui.tellus_minimap.advanced.map_source"), ClientMapSourceState.displayName());
      this.row(graphics, ROW_H * 2, Component.translatable("gui.tellus_minimap.advanced.place_data"), Component.translatable("gui.tellus_minimap.settings.guided"));
      this.row(graphics, ROW_H * 3, Component.translatable("gui.tellus_minimap.advanced.knowledge_data"), Component.translatable("gui.tellus_minimap.settings.guided"));
      this.row(graphics, ROW_H * 4, Component.translatable("gui.tellus_minimap.advanced.storage"));
   }

   private void renderExpertRows(GuiGraphics graphics) {
      this.row(graphics, 0, Component.translatable("gui.tellus_minimap.advanced.diagnostics"));
      this.row(graphics, ROW_H, Component.translatable("gui.tellus_minimap.settings.expert_network"), Component.translatable("gui.tellus_minimap.settings.expert_warning"));
   }

   private void row(GuiGraphics graphics, int virtualY, Component label) { this.row(graphics, virtualY, label, null); }

   private void row(GuiGraphics graphics, int virtualY, Component label, Component detail) {
      int y = this.rowY(virtualY);
      if (!this.rowVisible(y)) return;
      graphics.drawString(this.font, label, this.contentX + 2, y + (detail == null ? 13 : 7), TellusUi.TEXT, false);
      if (detail != null && !detail.getString().isBlank()) {
         int max = Math.max(20, this.controlsWidth - 126);
         String fitted = this.font.plainSubstrByWidth(detail.getString(), max);
         graphics.drawString(this.font, fitted, this.contentX + 2, y + 19, TellusUi.MUTED, false);
      }
      TellusUi.divider(graphics, this.contentX + 2, y + ROW_H - 1, Math.max(4, this.controlsWidth - 4));
   }

   private void renderRowWithCenterValue(GuiGraphics graphics, int virtualY, Component label, String value) {
      this.row(graphics, virtualY, label);
      int y = this.rowY(virtualY);
      if (!this.rowVisible(y)) return;
      int valueW = Math.min(126, Math.max(92, this.controlsWidth / 3));
      int centerX = this.contentX + this.controlsWidth - valueW / 2;
      graphics.drawCenteredString(this.font, value, centerX, y + 13, TellusUi.SECONDARY);
   }

   private void renderPreview(GuiGraphics graphics, int x, int y, int width, int height) {
      if (width < 96 || height < 96) return;
      graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.map.minimap.preview_live"), x, y - 14, TellusUi.MUTED, false);
      PreviewRect rect = this.previewRect();
      if (rect == null) return;
      MinimapThemeColors colors = MinimapThemeColors.current();
      float opacity = ClientMinimapState.visible() ? ClientMinimapState.opacity() : 0.36F;
      TellusUi.roundedRect(graphics, rect.x() + 3, rect.y() + 4, rect.size(), rect.size(), 3, TellusUi.alpha(colors.shadow(), opacity));
      TellusUi.roundedRect(graphics, rect.x() - 1, rect.y() - 1, rect.size() + 2, rect.size() + 2, 3, TellusUi.alpha(colors.frame(), opacity));
      if (this.livePreviewMap != null) {
         // This is the same SlippyMap tile renderer and player component used by the full map.
         // It is render-only here so the settings preview cannot steal mouse/scroll input.
         this.livePreviewMap.render(graphics, -10000, -10000, 0.0F);
      } else {
         graphics.fill(rect.x(), rect.y(), rect.x() + rect.size(), rect.y() + rect.size(), TellusUi.alpha(0xFF20262D, opacity));
         String unavailable = Component.translatable("gui.tellus_minimap.map.minimap.preview_unavailable").getString();
         graphics.drawCenteredString(this.font, this.font.plainSubstrByWidth(unavailable, Math.max(40, rect.size() - 16)),
            rect.x() + rect.size() / 2, rect.y() + rect.size() / 2 - 4, TellusUi.MUTED);
      }
   }

   @Override
   public void removed() {
      this.closeLivePreview();
      super.removed();
   }

   @Override
   public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }

   private enum Category {
      MINIMAP("gui.tellus_minimap.settings.category.minimap", ROW_H * 4),
      DISPLAY("gui.tellus_minimap.settings.category.display", ROW_H * 9),
      DATA("gui.tellus_minimap.settings.category.data", ROW_H * 5),
      EXPERT("gui.tellus_minimap.settings.category.expert", ROW_H * 2);

      final String key;
      final int height;
      Category(String key, int height) { this.key = key; this.height = height; }
      int contentHeight() { return this.height; }
   }
}
