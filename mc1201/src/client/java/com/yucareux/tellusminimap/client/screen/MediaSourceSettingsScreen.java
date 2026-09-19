package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.config.VideoDiscoveryMode;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Safe-by-default video/media discovery settings. */
public final class MediaSourceSettingsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private final Screen parent;
   private int panelX, panelY, panelWidth, panelHeight, contentTop, footerTop, rowHeight;
   private boolean compact;

   public MediaSourceSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.media.title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(620, Math.max(104, this.width - 8));
      this.panelHeight = Math.min(340, Math.max(92, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 245 || this.panelWidth < 390;
      this.contentTop = this.panelY + (this.compact ? 23 : 36);
      this.footerTop = this.panelY + this.panelHeight - (this.compact ? 23 : 32);
      this.rowHeight = Math.max(18, (this.footerTop - this.contentTop) / 4);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      int actionW = Math.min(this.compact ? 118 : 178, Math.max(74, w / 3)), bh = this.compact ? 18 : 22;
      int ax = x + w - actionW;
      add(ax, actionW, bh, 0, Component.translatable("gui.tellus_minimap.media.mode." + ClientConfig.configuredVideoDiscoveryMode().name().toLowerCase(java.util.Locale.ROOT)),
         () -> { ClientConfig.saveVideoDiscoveryMode(ClientConfig.configuredVideoDiscoveryMode().next()); this.init(); });
      add(ax, actionW, bh, 1, Component.translatable("gui.tellus_minimap.media.youtube_setup"),
         () -> { if (this.minecraft != null) this.minecraft.setScreen(new YouTubeApiKeyScreen(this)); });
      add(ax, actionW, bh, 2, Component.translatable(ClientConfig.neutralMediaFilterEnabled() ? "options.on" : "options.off"),
         () -> { ClientConfig.saveNeutralMediaFilter(!ClientConfig.neutralMediaFilterEnabled()); this.init(); });
      add(ax, actionW, bh, 3, Component.translatable("gui.tellus_minimap.media.legal_open"),
         () -> { if (this.minecraft != null) this.minecraft.setScreen(new DataSourceLegalScreen(this)); });
      int doneW = Math.min(160, Math.max(72, w));
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - doneW / 2, this.footerTop + 2, doneW,
         Math.max(16, this.panelY + this.panelHeight - this.footerTop - 5), Component.translatable("gui.done"), b -> this.onClose()));
   }

   private void add(int x, int w, int h, int row, Component text, Runnable action) {
      int y = this.contentTop + row * this.rowHeight + Math.max(1, (this.rowHeight - h) / 2);
      this.addRenderableWidget(TellusButton.surface(x, y, w, h, text, b -> action.run()));
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      graphics.drawString(this.font, this.title, x, this.panelY + (this.compact ? 7 : 13), TellusUi.TEXT, false);
      if (!this.compact) {
         String experimental = Component.translatable("gui.tellus_minimap.media.experimental_note").getString();
         int maxWidth = Math.max(40, w - this.font.width(this.title) - 12);
         graphics.drawString(this.font, this.font.plainSubstrByWidth(experimental, maxWidth),
            x + this.font.width(this.title) + 12, this.panelY + 13, 0xFFE0B36A, false);
      }
      section(graphics, 0, "gui.tellus_minimap.media.mode_title", "gui.tellus_minimap.media.mode_note", TellusUi.SUCCESS);
      section(graphics, 1, "gui.tellus_minimap.media.global_video_title",
         ClientConfig.configuredYouTubeApiKey().isBlank() ? "gui.tellus_minimap.media.youtube_unconfigured" : "gui.tellus_minimap.media.youtube_configured",
         ClientConfig.configuredYouTubeApiKey().isBlank() ? TellusUi.MUTED : TellusUi.SUCCESS);
      section(graphics, 2, "gui.tellus_minimap.media.neutral_filter_title", "gui.tellus_minimap.media.neutral_filter_note",
         ClientConfig.neutralMediaFilterEnabled() ? TellusUi.SUCCESS : TellusUi.MUTED);
      section(graphics, 3, "gui.tellus_minimap.media.legal_title", "gui.tellus_minimap.media.legal_note", TellusUi.MUTED);
      super.render(graphics, mouseX, mouseY, delta);
   }

   private void section(GuiGraphics g, int row, String titleKey, String noteKey, int color) {
      int x = this.panelX + 10, w = this.panelWidth - 20, y = this.contentTop + row * this.rowHeight;
      int reserve = Math.min(this.compact ? 126 : 188, Math.max(82, w / 3 + 8)), tw = Math.max(30, w - reserve - 14);
      TellusUi.roundedRect(g, x, y + Math.max(5, this.rowHeight / 2 - 3), 7, 7, 2, color);
      g.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable(titleKey).getString(), tw), x + 13, y + Math.max(3, this.compact ? 5 : 8), TellusUi.TEXT, false);
      if (!this.compact && this.rowHeight >= 38) g.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable(noteKey).getString(), tw), x + 13, y + 22, TellusUi.MUTED, false);
      if (row < 3) TellusUi.divider(g, x, y + this.rowHeight - 1, w);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
