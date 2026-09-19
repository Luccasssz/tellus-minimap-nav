package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Place-name setup. Normal players only see routing and optional provider keys. */
public final class GeocodingSourceSettingsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final int ROWS = 5;
   private final Screen parent;
   private int panelX, panelY, panelWidth, panelHeight, contentTop, footerTop, rowHeight;
   private boolean compact;

   public GeocodingSourceSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.geocoding_sources.title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(640, Math.max(96, this.width - 8));
      this.panelHeight = Math.min(390, Math.max(104, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 290 || this.panelWidth < 390;
      this.contentTop = this.panelY + (this.compact ? 23 : 36);
      this.footerTop = this.panelY + this.panelHeight - (this.compact ? 23 : 32);
      this.rowHeight = Math.max(18, (this.footerTop - this.contentTop) / ROWS);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      int actionW = Math.min(this.compact ? 112 : 170, Math.max(70, w / 3));
      int buttonH = this.compact ? 18 : 22;

      addAction(x, w, actionW, buttonH, 0,
         Component.translatable("gui.tellus_minimap.quick_setup.title"),
         b -> { if (this.minecraft != null) this.minecraft.setScreen(new QuickDataSetupScreen(this)); }, false, "gui.tellus_minimap.geocoding_sources.tip.quick");
      addAction(x, w, actionW, buttonH, 1, Component.translatable("gui.tellus_minimap.geocoding_sources.bdc_setup"),
         b -> { if (this.minecraft != null) this.minecraft.setScreen(new BigDataCloudKeyScreen(this)); }, false, "gui.tellus_minimap.geocoding_sources.tip.bdc");
      addAction(x, w, actionW, buttonH, 2, Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_setup"),
         b -> { if (this.minecraft != null) this.minecraft.setScreen(new GeoapifyKeyScreen(this)); }, false, "gui.tellus_minimap.geocoding_sources.tip.geoapify");
      addAction(x, w, actionW, buttonH, 3, Component.translatable("gui.tellus_minimap.geocoding_sources.amap_setup"),
         b -> { if (this.minecraft != null) this.minecraft.setScreen(new AMapGeocodingKeyScreen(this)); }, false, "gui.tellus_minimap.geocoding_sources.tip.region");
      addAction(x, w, actionW, buttonH, 4, Component.translatable("gui.tellus_minimap.geocoding_sources.expert_open"),
         b -> { if (this.minecraft != null) this.minecraft.setScreen(new GeocodingExpertSettingsScreen(this)); }, true, "gui.tellus_minimap.geocoding_sources.tip.advanced");

      int doneW = Math.min(160, Math.max(72, w));
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - doneW / 2, this.footerTop + 2, doneW,
         Math.max(16, this.panelY + this.panelHeight - this.footerTop - 5), Component.translatable("gui.done"), b -> this.onClose()));
   }

   private void addAction(int x, int w, int actionW, int buttonH, int row, Component label, net.minecraft.client.gui.components.Button.OnPress press, boolean arrow, String tooltipKey) {
      int y = this.contentTop + this.rowHeight * row + Math.max(1, (this.rowHeight - buttonH) / 2);
      this.addRenderableWidget(new TellusButton(x + w - actionW, y, actionW, buttonH, label, press,
         arrow ? TellusButton.Style.GHOST : TellusButton.Style.SURFACE, arrow ? TellusIcons.Glyph.CHEVRON_RIGHT : null)
         .withTooltip(Component.translatable(tooltipKey)));
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      graphics.drawString(this.font, this.font.plainSubstrByWidth(this.title.getString(), Math.max(30, w)), x,
         this.panelY + (this.compact ? 7 : 13), TellusUi.TEXT, false);
      boolean bdc = !ClientConfig.configuredBigDataCloudKey().isBlank();
      boolean geoapify = !ClientConfig.configuredGeoapifyKey().isBlank();
      boolean amap = !ClientConfig.configuredAMapWebKey().isBlank();
      renderSection(graphics, 0, Component.translatable("gui.tellus_minimap.geocoding_sources.routing_title"),
         Component.translatable("gui.tellus_minimap.geocoding_sources.routing_note"), TellusUi.SUCCESS);
      renderSection(graphics, 1, Component.translatable("gui.tellus_minimap.geocoding_sources.bdc_title"),
         Component.translatable(bdc ? "gui.tellus_minimap.geocoding_sources.bdc_configured" : "gui.tellus_minimap.geocoding_sources.bdc_note"),
         bdc ? TellusUi.SUCCESS : TellusUi.MUTED);
      renderSection(graphics, 2, Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_title"),
         Component.translatable(geoapify ? "gui.tellus_minimap.geocoding_sources.geoapify_configured" : "gui.tellus_minimap.geocoding_sources.geoapify_note"),
         geoapify ? TellusUi.SUCCESS : TellusUi.MUTED);
      renderSection(graphics, 3, Component.translatable("gui.tellus_minimap.geocoding_sources.east_asia_title"),
         Component.translatable(amap ? "gui.tellus_minimap.geocoding_sources.amap_configured" : "gui.tellus_minimap.geocoding_sources.east_asia_note"),
         amap ? TellusUi.SUCCESS : TellusUi.MUTED);
      renderSection(graphics, 4, Component.translatable("gui.tellus_minimap.geocoding_sources.expert_label"),
         Component.translatable("gui.tellus_minimap.geocoding_sources.expert_note"), TellusUi.MUTED);
      super.render(graphics, mouseX, mouseY, delta);
   }

   private void renderSection(GuiGraphics graphics, int index, Component title, Component note, int color) {
      int x = this.panelX + 10, w = this.panelWidth - 20;
      int y = this.contentTop + index * this.rowHeight;
      int actionReserve = Math.min(this.compact ? 120 : 180, Math.max(76, w / 3 + 8));
      int textWidth = Math.max(30, w - actionReserve - 14);
      TellusUi.roundedRect(graphics, x, y + Math.max(5, this.rowHeight / 2 - 3), 7, 7, 2, color);
      graphics.drawString(this.font, this.font.plainSubstrByWidth(title.getString(), textWidth), x + 13,
         y + Math.max(3, this.compact ? 5 : 8), TellusUi.TEXT, false);
      if (!this.compact && this.rowHeight >= 38) {
         graphics.drawString(this.font, this.font.plainSubstrByWidth(note.getString(), textWidth), x + 13, y + 22, TellusUi.MUTED, false);
      }
      if (index < ROWS - 1) TellusUi.divider(graphics, x, y + this.rowHeight - 1, w);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
