package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.security.CredentialStore;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Simple Geoapify API-key setup. */
public final class GeoapifyKeyScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   static final String PROPERTY = "tellusminimap.geoapify.key";
   private final Screen parent;
   private EditBox keyField;
   private int panelX, panelY, panelWidth, panelHeight, fieldY, guideY, footerY;
   private boolean compact;
   private Component saveError, notice;

   public GeoapifyKeyScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_key_title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(560, Math.max(108, this.width - 8));
      this.panelHeight = Math.min(286, Math.max(96, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 230 || this.panelWidth < 380;
      int x = this.panelX + 10, w = this.panelWidth - 20;
      this.footerY = this.panelY + this.panelHeight - (this.compact ? 21 : 29);
      this.guideY = this.compact ? this.panelY + 31 : this.panelY + 108;
      this.fieldY = this.compact ? this.panelY + 53 : this.panelY + 144;
      this.keyField = new EditBox(this.font, x, this.fieldY, w, this.compact ? 18 : 20,
         Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_key_field"));
      this.keyField.setMaxLength(2048);
      this.keyField.setHint(Component.translatable(CredentialStore.source(PROPERTY) == CredentialStore.Source.NONE
         ? "gui.tellus_minimap.geocoding_sources.geoapify_key_field"
         : "gui.tellus_minimap.geocoding_sources.geoapify_key_replace_hint"));
      this.keyField.active = !CredentialStore.systemOverride(PROPERTY);
      this.addRenderableWidget(this.keyField);
      this.addRenderableWidget(TellusButton.surface(x, this.guideY, Math.min(this.compact ? 146 : 180, w), this.compact ? 18 : 22,
         Component.translatable("gui.tellus_minimap.setup.open_geoapify"), b -> this.openOfficial()));

      int gap = this.compact ? 3 : 6;
      int buttonW = Math.max(30, (w - gap * 2) / 3), buttonH = this.compact ? 17 : 22;
      this.addRenderableWidget(TellusButton.primary(x, this.footerY, buttonW, buttonH,
         Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_key_save"), b -> this.save()));
      this.addRenderableWidget(new TellusButton(x + buttonW + gap, this.footerY, buttonW, buttonH,
         Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_key_clear"), b -> this.clearLocal(), TellusButton.Style.DANGER));
      this.addRenderableWidget(TellusButton.ghost(x + (buttonW + gap) * 2, this.footerY, buttonW, buttonH, CommonComponents.GUI_CANCEL, b -> this.onClose()));
      this.setInitialFocus(this.keyField);
   }

   private void openOfficial() {
      boolean opened = OfficialLinks.open("geoapify");
      this.notice = Component.translatable(opened ? "gui.tellus_minimap.setup.opened" : "gui.tellus_minimap.setup.open_failed");
   }

   private void save() {
      this.saveError = null;
      if (CredentialStore.systemOverride(PROPERTY)) { this.onClose(); return; }
      try {
         String value = this.keyField == null ? "" : this.keyField.getValue().trim();
         if (!value.isBlank()) CredentialStore.setLocal(PROPERTY, value);
         resetHealth();
         this.onClose();
      } catch (CredentialStore.PersistenceException failure) {
         this.saveError = Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_key_save_failed");
      }
   }

   private void clearLocal() {
      if (CredentialStore.systemOverride(PROPERTY)) return;
      try {
         CredentialStore.clearLocal(PROPERTY);
         if (this.keyField != null) this.keyField.setValue("");
         resetHealth();
         this.notice = Component.translatable("gui.tellus_minimap.setup.cleared");
      } catch (CredentialStore.PersistenceException failure) {
         this.saveError = Component.translatable("gui.tellus_minimap.geocoding_sources.geoapify_key_save_failed");
      }
   }

   private static void resetHealth() {
      DataSourceDiagnostics.get().clearMatching(DataSourceKind.REVERSE_GEOCODING, "");
      DataSourceDiagnostics.get().clearMatching(DataSourceKind.GEOCODING, "");
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      graphics.drawString(this.font, this.font.plainSubstrByWidth(this.title.getString(), w), x, this.panelY + (this.compact ? 6 : 13), TellusUi.TEXT, false);
      if (this.compact) {
         graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.geoapify.why").getString(), w), x, this.panelY + 19, TellusUi.MUTED, false);
      } else {
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 1, Component.translatable("gui.tellus_minimap.geoapify.step1")), x, this.panelY + 40, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 2, Component.translatable("gui.tellus_minimap.geoapify.step2")), x, this.panelY + 58, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 3, Component.translatable("gui.tellus_minimap.geoapify.step3")), x, this.panelY + 76, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.geoapify.why").getString(), w), x, this.panelY + 95, TellusUi.MUTED, false);
      }
      Component status = Component.translatable(CredentialStore.systemOverride(PROPERTY)
         ? "gui.tellus_minimap.geocoding_sources.geoapify_key_system"
         : CredentialStore.source(PROPERTY) == CredentialStore.Source.LOCAL_CONFIG
            ? "gui.tellus_minimap.geocoding_sources.geoapify_key_saved"
            : "gui.tellus_minimap.geocoding_sources.geoapify_key_missing");
      int statusY = this.fieldY + (this.compact ? 21 : 27);
      if (statusY + 9 < this.footerY) graphics.drawString(this.font, this.font.plainSubstrByWidth(status.getString(), w), x, statusY, TellusUi.MUTED, false);
      if (!this.compact && statusY + 24 < this.footerY) graphics.drawString(this.font,
         this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.geoapify.legal_note").getString(), w), x, statusY + 14, TellusUi.MUTED, false);
      Component feedback = this.saveError != null ? this.saveError : this.notice;
      if (feedback != null && statusY + 38 < this.footerY) graphics.drawString(this.font, this.font.plainSubstrByWidth(feedback.getString(), w), x, statusY + 28,
         this.saveError != null ? TellusUi.ERROR : TellusUi.SUCCESS, false);
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
