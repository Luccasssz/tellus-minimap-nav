package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.atlas.AtlasSession;
import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.security.CredentialStore;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Beginner-friendly Baidu Baike credential wizard. */
public final class BaiduBaikeKeyScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final String PROPERTY = "tellusminimap.baike.baiduKey";
   private final Screen parent;
   private EditBox keyField;
   private int panelX, panelY, panelWidth, panelHeight, fieldY, guideY, footerY;
   private boolean compact;
   private Component error, notice;

   public BaiduBaikeKeyScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.knowledge_sources.baidu_title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(560, Math.max(108, this.width - 8));
      this.panelHeight = Math.min(300, Math.max(96, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 240 || this.panelWidth < 380;
      int x = this.panelX + 10, w = this.panelWidth - 20;
      this.footerY = this.panelY + this.panelHeight - (this.compact ? 21 : 29);
      this.guideY = this.compact ? this.panelY + 31 : this.panelY + 116;
      this.fieldY = this.compact ? this.panelY + 53 : this.panelY + 153;
      int fieldH = this.compact ? 18 : 20;
      this.keyField = new EditBox(this.font, x, this.fieldY, w, fieldH, Component.translatable("gui.tellus_minimap.knowledge_sources.baidu_key"));
      this.keyField.setMaxLength(4096);
      this.keyField.setValue("");
      this.keyField.setHint(Component.translatable(CredentialStore.source(PROPERTY) == CredentialStore.Source.NONE
         ? "gui.tellus_minimap.knowledge_sources.baidu_key" : "gui.tellus_minimap.setup.replace_secret"));
      this.keyField.active = !CredentialStore.systemOverride(PROPERTY);
      this.addRenderableWidget(this.keyField);
      this.addRenderableWidget(TellusButton.surface(x, this.guideY, Math.min(this.compact ? 146 : 180, w), this.compact ? 18 : 22,
         Component.translatable("gui.tellus_minimap.setup.open_baidu"), b -> this.openOfficial()));
      int gap = this.compact ? 3 : 6, buttonW = Math.max(30, (w - gap * 2) / 3), buttonH = this.compact ? 17 : 22;
      this.addRenderableWidget(TellusButton.primary(x, this.footerY, buttonW, buttonH, Component.translatable("gui.tellus_minimap.knowledge_sources.save"), b -> this.save()));
      this.addRenderableWidget(new TellusButton(x + buttonW + gap, this.footerY, buttonW, buttonH,
         Component.translatable("gui.tellus_minimap.geocoding_sources.amap_key_clear"), b -> this.clear(), TellusButton.Style.DANGER));
      this.addRenderableWidget(TellusButton.ghost(x + (buttonW + gap) * 2, this.footerY, buttonW, buttonH, CommonComponents.GUI_CANCEL, b -> this.onClose()));
      this.setInitialFocus(this.keyField);
   }

   private void openOfficial() {
      boolean opened = OfficialLinks.open("baidu");
      this.notice = Component.translatable(opened ? "gui.tellus_minimap.setup.opened" : "gui.tellus_minimap.setup.open_failed");
   }

   private void save() {
      this.error = null;
      if (CredentialStore.systemOverride(PROPERTY)) { this.onClose(); return; }
      String value = this.keyField == null ? "" : this.keyField.getValue().trim();
      try {
         if (!value.isBlank()) CredentialStore.setLocal(PROPERTY, value);
         AtlasSession.get().clearSession(); this.onClose();
      } catch (CredentialStore.PersistenceException failure) {
         this.error = Component.translatable("gui.tellus_minimap.knowledge_sources.save_failed");
      }
   }

   private void clear() {
      this.error = null;
      if (CredentialStore.systemOverride(PROPERTY)) return;
      try {
         CredentialStore.clearLocal(PROPERTY);
         if (this.keyField != null) this.keyField.setValue("");
         AtlasSession.get().clearSession();
         this.notice = Component.translatable("gui.tellus_minimap.setup.cleared");
      } catch (CredentialStore.PersistenceException failure) {
         this.error = Component.translatable("gui.tellus_minimap.knowledge_sources.save_failed");
      }
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      graphics.drawString(this.font, this.font.plainSubstrByWidth(this.title.getString(), w), x, this.panelY + (this.compact ? 6 : 13), TellusUi.TEXT, false);
      if (this.compact) {
         graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.baidu.why").getString(), w), x, this.panelY + 19, TellusUi.MUTED, false);
      } else {
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 1, Component.translatable("gui.tellus_minimap.baidu.step1")), x, this.panelY + 42, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 2, Component.translatable("gui.tellus_minimap.baidu.step2")), x, this.panelY + 60, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 3, Component.translatable("gui.tellus_minimap.baidu.step3")), x, this.panelY + 78, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.baidu.why").getString(), w), x, this.panelY + 97, TellusUi.MUTED, false);
      }
      boolean configured = CredentialStore.source(PROPERTY) != CredentialStore.Source.NONE;
      Component status = Component.translatable(configured ? "gui.tellus_minimap.knowledge_sources.baidu_configured" : "gui.tellus_minimap.knowledge_sources.baidu_missing");
      int statusY = this.fieldY + (this.compact ? 21 : 27);
      if (statusY + 9 < this.footerY) graphics.drawString(this.font, this.font.plainSubstrByWidth(status.getString(), w), x, statusY, configured ? TellusUi.SUCCESS : TellusUi.MUTED, false);
      if (!this.compact && statusY + 24 < this.footerY) graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.baidu.security").getString(), w), x, statusY + 14, TellusUi.MUTED, false);
      Component feedback = this.error != null ? this.error : this.notice;
      if (feedback != null && statusY + 38 < this.footerY) graphics.drawString(this.font, this.font.plainSubstrByWidth(feedback.getString(), w), x, statusY + 28, this.error != null ? TellusUi.ERROR : TellusUi.SUCCESS, false);
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
