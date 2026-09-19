package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.minimap.ClientMinimapState;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Normal-player data setup. Source selection survives unrelated settings changes and never clears credentials. */
public final class QuickDataSetupScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final int ROWS = 6;
   private final Screen parent;
   private int panelX, panelY, panelWidth, panelHeight, contentTop, footerTop, rowHeight;
   private boolean compact;
   private Component notice;

   public QuickDataSetupScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.quick_setup.title"));
      this.parent = parent;
   }

   @Override protected void init() {
      // Opening the normal-player source chooser is an explicit request to use source selection.
      // Migrate any old TM50/TM51 public-only compatibility mode so selected fast sources cannot
      // remain silently dormant after the player changes unrelated settings.
      if (ClientConfig.configuredGeocodingMode() != com.yucareux.tellusminimap.client.config.GeocodingMode.AUTO_FAST) {
         ClientConfig.saveGeocodingMode(com.yucareux.tellusminimap.client.config.GeocodingMode.AUTO_FAST);
      }
      this.clearWidgets();
      this.panelWidth = Math.min(620, Math.max(112, this.width - 8));
      this.panelHeight = Math.min(408, Math.max(120, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 315 || this.panelWidth < 410;
      this.contentTop = this.panelY + (this.compact ? 26 : 45);
      this.footerTop = this.panelY + this.panelHeight - (this.compact ? 23 : 31);
      this.rowHeight = Math.max(19, (this.footerTop - this.contentTop) / ROWS);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      int bh = this.compact ? 18 : 21;
      int toggleW = this.compact ? 62 : 72;
      int configW = this.compact ? 80 : 108;

      addToggle(x, w, toggleW, bh, 0, "public", "gui.tellus_minimap.quick_setup.tip.public");
      addToggleAndConfigure(x, w, toggleW, configW, bh, 1, "bigdatacloud", "gui.tellus_minimap.quick_setup.tip.bdc",
         () -> new BigDataCloudKeyScreen(this));
      addToggleAndConfigure(x, w, toggleW, configW, bh, 2, "geoapify", "gui.tellus_minimap.quick_setup.tip.geoapify",
         () -> new GeoapifyKeyScreen(this));
      addToggle(x, w, toggleW, bh, 3, "amap", "gui.tellus_minimap.quick_setup.tip.region");

      int y4 = rowButtonY(4, bh);
      TellusButton web = new TellusButton(x + w - configW, y4, configW, bh,
         Component.translatable("gui.tellus_minimap.quick_setup.web_open"), b -> {
            if (this.minecraft != null) this.minecraft.setScreen(new WebKnowledgeSourceSettingsScreen(this));
         }, TellusButton.Style.GHOST, TellusIcons.Glyph.CHEVRON_RIGHT)
         .withTooltip(Component.translatable("gui.tellus_minimap.quick_setup.tip.web"));
      this.addRenderableWidget(web);

      int y5 = rowButtonY(5, bh);
      TellusButton more = new TellusButton(x + w - configW, y5, configW, bh,
         Component.translatable("gui.tellus_minimap.quick_setup.more"), b -> {
            if (this.minecraft != null) this.minecraft.setScreen(new GeocodingSourceSettingsScreen(this));
         }, TellusButton.Style.GHOST, TellusIcons.Glyph.CHEVRON_RIGHT)
         .withTooltip(Component.translatable("gui.tellus_minimap.quick_setup.tip.more"));
      this.addRenderableWidget(more);

      int restoreW = Math.min(132, Math.max(88, w / 4));
      this.addRenderableWidget(TellusButton.ghost(x, this.footerTop + 2, restoreW,
         Math.max(16, this.panelY + this.panelHeight - this.footerTop - 5),
         Component.translatable("gui.tellus_minimap.quick_setup.restore"), b -> this.restoreRecommended())
         .withTooltip(Component.translatable("gui.tellus_minimap.quick_setup.tip.restore")));
      int doneW = Math.min(160, Math.max(72, w / 3));
      this.addRenderableWidget(TellusButton.primary(this.panelX + this.panelWidth - doneW - 10, this.footerTop + 2, doneW,
         Math.max(16, this.panelY + this.panelHeight - this.footerTop - 5), Component.translatable("gui.done"), b -> this.onClose()));
   }

   private void restoreRecommended() {
      ClientConfig.restoreRecommendedDataSources();
      if (!ClientMinimapState.geocodingEnabled()) ClientMinimapState.toggleGeocoding();
      this.notice = Component.translatable("gui.tellus_minimap.quick_setup.applied");
      this.init();
   }

   private void addToggle(int x, int w, int toggleW, int bh, int row, String id, String tooltipKey) {
      TellusButton button = TellusButton.surface(x + w - toggleW, rowButtonY(row, bh), toggleW, bh,
         onOff(ClientConfig.geocodingSourceEnabled(id)), b -> {
            ClientConfig.saveGeocodingSourceEnabled(id, !ClientConfig.geocodingSourceEnabled(id)); this.init();
         }).withTooltip(Component.translatable(tooltipKey));
      this.addRenderableWidget(button);
   }

   private void addToggleAndConfigure(int x, int w, int toggleW, int configW, int bh, int row, String id, String tooltipKey,
      java.util.function.Supplier<Screen> destination) {
      int y = rowButtonY(row, bh);
      TellusButton toggle = TellusButton.surface(x + w - configW - toggleW - 4, y, toggleW, bh,
         onOff(ClientConfig.geocodingSourceEnabled(id)), b -> {
            ClientConfig.saveGeocodingSourceEnabled(id, !ClientConfig.geocodingSourceEnabled(id)); this.init();
         }).withTooltip(Component.translatable(tooltipKey));
      TellusButton configure = new TellusButton(x + w - configW, y, configW, bh,
         Component.translatable("gui.tellus_minimap.quick_setup.configure"), b -> {
            if (this.minecraft != null) this.minecraft.setScreen(destination.get());
         }, TellusButton.Style.GHOST, TellusIcons.Glyph.CHEVRON_RIGHT)
         .withTooltip(Component.translatable("gui.tellus_minimap.quick_setup.tip.configure"));
      this.addRenderableWidget(toggle);
      this.addRenderableWidget(configure);
   }

   private int rowButtonY(int row, int bh) {
      return this.contentTop + row * this.rowHeight + Math.max(1, (this.rowHeight - bh) / 2);
   }

   private static Component onOff(boolean enabled) {
      return Component.literal(enabled ? "✓ " : "○ ").append(Component.translatable(enabled ? "options.on" : "options.off"));
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      graphics.drawString(this.font, this.font.plainSubstrByWidth(this.title.getString(), w), x,
         this.panelY + (this.compact ? 7 : 12), TellusUi.TEXT, false);
      if (!this.compact) graphics.drawString(this.font,
         this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.quick_setup.subtitle").getString(), w),
         x, this.panelY + 27, TellusUi.MUTED, false);

      section(graphics, 0, "gui.tellus_minimap.quick_setup.public_title", "gui.tellus_minimap.quick_setup.public_note", TellusUi.SUCCESS);
      section(graphics, 1, "gui.tellus_minimap.quick_setup.bdc_title",
         ClientConfig.configuredBigDataCloudKey().isBlank() ? "gui.tellus_minimap.quick_setup.waiting_key" : "gui.tellus_minimap.quick_setup.ready", ClientConfig.configuredBigDataCloudKey().isBlank() ? TellusUi.MUTED : TellusUi.SUCCESS);
      section(graphics, 2, "gui.tellus_minimap.quick_setup.geoapify_title",
         ClientConfig.configuredGeoapifyKey().isBlank() ? "gui.tellus_minimap.quick_setup.waiting_key" : "gui.tellus_minimap.quick_setup.ready", ClientConfig.configuredGeoapifyKey().isBlank() ? TellusUi.MUTED : TellusUi.SUCCESS);
      section(graphics, 3, "gui.tellus_minimap.quick_setup.region_title", "gui.tellus_minimap.quick_setup.region_note", TellusUi.MUTED);
      section(graphics, 4, "gui.tellus_minimap.quick_setup.web_title", "gui.tellus_minimap.quick_setup.web_note",
         ClientConfig.allowPublicKnowledgeWebFallback() ? TellusUi.SUCCESS : TellusUi.MUTED);
      section(graphics, 5, "gui.tellus_minimap.quick_setup.more_title", "gui.tellus_minimap.quick_setup.more_note", TellusUi.MUTED);
      if (this.notice != null && !this.compact) graphics.drawString(this.font, this.notice, x, this.footerTop - 12, TellusUi.SUCCESS, false);
      super.render(graphics, mouseX, mouseY, delta);
   }

   private void section(GuiGraphics graphics, int row, String titleKey, String noteKey, int color) {
      int x = this.panelX + 10, w = this.panelWidth - 20;
      int y = this.contentTop + row * this.rowHeight;
      int actionReserve = Math.min(this.compact ? 160 : 205, Math.max(94, w / 3 + 34));
      int textWidth = Math.max(30, w - actionReserve - 14);
      TellusUi.roundedRect(graphics, x, y + Math.max(5, this.rowHeight / 2 - 3), 7, 7, 2, color);
      graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable(titleKey).getString(), textWidth), x + 13,
         y + Math.max(3, this.compact ? 5 : 7), TellusUi.TEXT, false);
      if (!this.compact && this.rowHeight >= 36) graphics.drawString(this.font,
         this.font.plainSubstrByWidth(Component.translatable(noteKey).getString(), textWidth), x + 13, y + 21, TellusUi.MUTED, false);
      if (row < ROWS - 1) TellusUi.divider(graphics, x, y + this.rowHeight - 1, w);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
