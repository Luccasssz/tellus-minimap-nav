package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** TM52.2 explicit web-knowledge source chooser. */
public final class WebKnowledgeSourceSettingsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private final Screen parent;
   private int panelX, panelY, panelWidth, contentTop, rowHeight;

   public WebKnowledgeSourceSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.web_knowledge.title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(540, Math.max(220, this.width - 20));
      int panelHeight = Math.min(286, Math.max(170, this.height - 20));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - panelHeight / 2;
      this.contentTop = this.panelY + 38;
      this.rowHeight = Math.max(28, (panelHeight - 78) / 4);
      int x = this.panelX + 12;
      int w = this.panelWidth - 24;
      int buttonW = 92;
      addToggle(x, w, buttonW, 0, ClientConfig.allowPublicKnowledgeWebFallback(), "gui.tellus_minimap.web_knowledge.enabled", () ->
         ClientConfig.savePublicKnowledgeWebFallback(!ClientConfig.allowPublicKnowledgeWebFallback()));
      addSourceToggle(x, w, buttonW, 1, "baidu", "gui.tellus_minimap.web_knowledge.baidu");
      addSourceToggle(x, w, buttonW, 2, "atlas", "gui.tellus_minimap.web_knowledge.atlas");
      addSourceToggle(x, w, buttonW, 3, "mediawiki", "gui.tellus_minimap.web_knowledge.mediawiki");
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - 70, this.panelY + panelHeight - 29, 140, 21,
         Component.translatable("gui.done"), b -> this.onClose()));
   }

   private void addSourceToggle(int x, int w, int buttonW, int row, String id, String labelKey) {
      boolean enabled = ClientConfig.knowledgeWebSourceEnabled(id);
      addToggle(x, w, buttonW, row, enabled, labelKey, () -> ClientConfig.saveKnowledgeWebSourceEnabled(id, !enabled));
   }

   private void addToggle(int x, int w, int buttonW, int row, boolean enabled, String labelKey, Runnable toggle) {
      int y = this.contentTop + row * this.rowHeight;
      this.addRenderableWidget(TellusButton.surface(x + w - buttonW, y + 3, buttonW, 20,
         Component.translatable(enabled ? "options.on" : "options.off"), b -> { toggle.run(); this.init(); }));
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      int panelHeight = Math.min(286, Math.max(170, this.height - 20));
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      graphics.drawString(this.font, this.title, this.panelX + 12, this.panelY + 13, TellusUi.TEXT, false);
      String[] keys = {"gui.tellus_minimap.web_knowledge.enabled", "gui.tellus_minimap.web_knowledge.baidu", "gui.tellus_minimap.web_knowledge.atlas", "gui.tellus_minimap.web_knowledge.mediawiki"};
      for (int i = 0; i < keys.length; i++) {
         int y = this.contentTop + i * this.rowHeight;
         graphics.drawString(this.font, Component.translatable(keys[i]), this.panelX + 12, y + 8, TellusUi.TEXT, false);
         if (i < keys.length - 1) TellusUi.divider(graphics, this.panelX + 12, y + this.rowHeight - 2, this.panelWidth - 24);
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
