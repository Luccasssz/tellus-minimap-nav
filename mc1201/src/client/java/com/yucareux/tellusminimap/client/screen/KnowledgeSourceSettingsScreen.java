package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.config.KnowledgePolicy;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** TM52.2 global encyclopedia source chooser. Sources are never enabled/disabled by place nationality. */
public final class KnowledgeSourceSettingsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final int ROWS = 7;
   private final Screen parent;
   private int panelX, panelY, panelWidth, panelHeight, contentTop, footerTop, rowHeight;
   private boolean compact;

   public KnowledgeSourceSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.knowledge_sources.title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(650, Math.max(250, this.width - 8));
      this.panelHeight = Math.min(430, Math.max(150, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 320 || this.panelWidth < 410;
      this.contentTop = this.panelY + (this.compact ? 24 : 38);
      this.footerTop = this.panelY + this.panelHeight - (this.compact ? 24 : 32);
      this.rowHeight = Math.max(18, (this.footerTop - this.contentTop) / ROWS);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      int bh = this.compact ? 18 : 21;
      int actionW = this.compact ? 84 : 112;

      addAction(x, w, actionW, bh, 0, Component.translatable("gui.tellus_minimap.knowledge_sources.auto_button"), () -> {
         KnowledgePolicy current = ClientConfig.configuredKnowledgePolicy();
         KnowledgePolicy[] values = KnowledgePolicy.values();
         ClientConfig.saveKnowledgePolicy(values[(current.ordinal() + 1) % values.length]);
      }, false);
      addSourceToggle(x, w, actionW, bh, 1, "wikimedia");
      addSourceToggle(x, w, actionW, bh, 2, "baidu");
      addSourceToggle(x, w, actionW, bh, 3, "atlas_global");
      addAction(x, w, actionW, bh, 4, Component.translatable("gui.tellus_minimap.knowledge_sources.web_open"), () -> {
         if (this.minecraft != null) this.minecraft.setScreen(new WebKnowledgeSourceSettingsScreen(this));
      }, true);
      addAction(x, w, actionW, bh, 5, Component.translatable("gui.tellus_minimap.knowledge_sources.media_open"), () -> {
         if (this.minecraft != null) this.minecraft.setScreen(new MediaSourceSettingsScreen(this));
      }, true);
      addAction(x, w, actionW, bh, 6, Component.translatable("gui.tellus_minimap.knowledge_sources.expert_open"), () -> {
         if (this.minecraft != null) this.minecraft.setScreen(new KnowledgeExpertSettingsScreen(this));
      }, true);

      // Baidu setup remains a normal-player path: a small secondary button only when space allows.
      if (!this.compact) {
         int configW = 92;
         int y = rowY(2, bh);
         this.addRenderableWidget(new TellusButton(x + w - actionW - configW - 4, y, configW, bh,
            Component.translatable("gui.tellus_minimap.quick_setup.configure"), b -> {
               if (this.minecraft != null) this.minecraft.setScreen(new BaiduBaikeKeyScreen(this));
            }, TellusButton.Style.GHOST, TellusIcons.Glyph.CHEVRON_RIGHT));
      }

      int doneW = Math.min(160, Math.max(72, w / 3));
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - doneW / 2, this.footerTop + 2, doneW,
         Math.max(16, this.panelY + this.panelHeight - this.footerTop - 5), Component.translatable("gui.done"), b -> this.onClose()));
   }

   private void addSourceToggle(int x, int w, int actionW, int bh, int row, String id) {
      boolean enabled = "atlas_global".equals(id)
         ? ClientConfig.knowledgeSourceEnabled("atlas_global") || ClientConfig.knowledgeSourceEnabled("atlas_regional")
         : ClientConfig.knowledgeSourceEnabled(id);
      addAction(x, w, actionW, bh, row, onOff(enabled), () -> {
         if ("atlas_global".equals(id)) {
            boolean next = !(ClientConfig.knowledgeSourceEnabled("atlas_global") || ClientConfig.knowledgeSourceEnabled("atlas_regional"));
            ClientConfig.saveKnowledgeSourceEnabled("atlas_global", next);
            ClientConfig.saveKnowledgeSourceEnabled("atlas_regional", next);
         } else ClientConfig.saveKnowledgeSourceEnabled(id, !ClientConfig.knowledgeSourceEnabled(id));
      }, false);
   }

   private void addAction(int x, int w, int actionW, int bh, int row, Component text, Runnable action, boolean arrow) {
      int y = rowY(row, bh);
      this.addRenderableWidget(new TellusButton(x + w - actionW, y, actionW, bh, text, b -> { action.run(); if (this.minecraft != null && this.minecraft.screen == this) this.init(); },
         arrow ? TellusButton.Style.GHOST : TellusButton.Style.SURFACE, arrow ? TellusIcons.Glyph.CHEVRON_RIGHT : null));
   }

   private int rowY(int row, int bh) { return this.contentTop + row * this.rowHeight + Math.max(1, (this.rowHeight - bh) / 2); }
   private static Component onOff(boolean enabled) { return Component.translatable(enabled ? "options.on" : "options.off"); }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      graphics.drawString(this.font, this.title, this.panelX + 10, this.panelY + (this.compact ? 7 : 13), TellusUi.TEXT, false);
      String[] labels = {
         "gui.tellus_minimap.knowledge_sources.smart_title",
         "gui.tellus_minimap.knowledge_sources.wikimedia_title",
         "gui.tellus_minimap.knowledge_sources.baidu_title",
         "gui.tellus_minimap.knowledge_sources.atlas_title",
         "gui.tellus_minimap.knowledge_sources.web_fallback_title",
         "gui.tellus_minimap.knowledge_sources.media_title",
         "gui.tellus_minimap.knowledge_sources.expert_label"
      };
      String[] notes = {
         "gui.tellus_minimap.knowledge_sources.smart_note",
         "gui.tellus_minimap.knowledge_sources.wikimedia_note",
         ClientConfig.configuredBaiduBaikeApiKey().isBlank() ? "gui.tellus_minimap.knowledge_sources.baidu_unconfigured" : "gui.tellus_minimap.knowledge_sources.baidu_configured",
         "gui.tellus_minimap.knowledge_sources.atlas_note",
         "gui.tellus_minimap.knowledge_sources.web_fallback_note",
         "gui.tellus_minimap.knowledge_sources.media_note",
         "gui.tellus_minimap.knowledge_sources.expert_note"
      };
      for (int i = 0; i < ROWS; i++) section(graphics, i, labels[i], notes[i]);
      super.render(graphics, mouseX, mouseY, delta);
   }

   private void section(GuiGraphics graphics, int row, String titleKey, String noteKey) {
      int x = this.panelX + 10, w = this.panelWidth - 20, y = this.contentTop + row * this.rowHeight;
      int reserve = this.compact ? 98 : (row == 2 ? 224 : 126);
      int textWidth = Math.max(30, w - reserve - 14);
      graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable(titleKey).getString(), textWidth), x + 3, y + Math.max(3, this.compact ? 5 : 7), TellusUi.TEXT, false);
      if (!this.compact && this.rowHeight >= 34) graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable(noteKey).getString(), textWidth), x + 3, y + 20, TellusUi.MUTED, false);
      if (row < ROWS - 1) TellusUi.divider(graphics, x, y + this.rowHeight - 1, w);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
