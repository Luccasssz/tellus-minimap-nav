package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.security.CredentialStore;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** YouTube Data API key setup. The key is used only for metadata search, never for video downloading. */
public final class YouTubeApiKeyScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   static final String PROPERTY = "tellusminimap.youtube.apiKey";
   private final Screen parent;
   private EditBox keyField;
   private int panelX, panelY, panelWidth, panelHeight, footerY;
   private boolean compact;
   private Component feedback;

   public YouTubeApiKeyScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.media.youtube_key_title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(560, Math.max(108, this.width - 8));
      this.panelHeight = Math.min(270, Math.max(96, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 215 || this.panelWidth < 380;
      int x = this.panelX + 10, w = this.panelWidth - 20;
      int guideY = this.panelY + (this.compact ? 31 : 102);
      int fieldY = this.panelY + (this.compact ? 54 : 137);
      this.footerY = this.panelY + this.panelHeight - (this.compact ? 21 : 29);
      this.addRenderableWidget(TellusButton.surface(x, guideY, Math.min(190, w), this.compact ? 18 : 22,
         Component.translatable("gui.tellus_minimap.setup.open_youtube"), b -> {
            boolean opened = OfficialLinks.open("youtube");
            this.feedback = Component.translatable(opened ? "gui.tellus_minimap.setup.opened" : "gui.tellus_minimap.setup.open_failed");
         }).withTooltip(Component.translatable("gui.tellus_minimap.setup.tip.youtube")));
      this.keyField = new EditBox(this.font, x, fieldY, w, this.compact ? 18 : 20, Component.translatable("gui.tellus_minimap.media.youtube_key_field"));
      this.keyField.setMaxLength(2048);
      this.keyField.setHint(Component.translatable(CredentialStore.source(PROPERTY) == CredentialStore.Source.NONE
         ? "gui.tellus_minimap.media.youtube_key_field" : "gui.tellus_minimap.setup.replace_secret"));
      this.keyField.active = !CredentialStore.systemOverride(PROPERTY);
      this.addRenderableWidget(this.keyField);
      int gap = this.compact ? 3 : 6, bw = Math.max(30, (w - gap * 2) / 3), bh = this.compact ? 17 : 22;
      this.addRenderableWidget(TellusButton.primary(x, this.footerY, bw, bh, Component.translatable("gui.tellus_minimap.media.youtube_key_save"), b -> this.save()));
      this.addRenderableWidget(new TellusButton(x + bw + gap, this.footerY, bw, bh, Component.translatable("gui.tellus_minimap.media.youtube_key_clear"),
         b -> this.clear(), TellusButton.Style.DANGER));
      this.addRenderableWidget(TellusButton.ghost(x + (bw + gap) * 2, this.footerY, bw, bh, CommonComponents.GUI_CANCEL, b -> this.onClose()));
      this.setInitialFocus(this.keyField);
   }

   private void save() {
      if (CredentialStore.systemOverride(PROPERTY)) { this.onClose(); return; }
      try {
         String value = this.keyField == null ? "" : this.keyField.getValue().trim();
         if (!value.isBlank()) CredentialStore.setLocal(PROPERTY, value);
         this.onClose();
      } catch (RuntimeException error) { this.feedback = Component.translatable("gui.tellus_minimap.media.key_save_failed"); }
   }

   private void clear() {
      if (CredentialStore.systemOverride(PROPERTY)) return;
      try {
         CredentialStore.clearLocal(PROPERTY);
         if (this.keyField != null) this.keyField.setValue("");
         this.feedback = Component.translatable("gui.tellus_minimap.setup.cleared");
      } catch (RuntimeException error) { this.feedback = Component.translatable("gui.tellus_minimap.media.key_save_failed"); }
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10, w = this.panelWidth - 20;
      graphics.drawString(this.font, this.font.plainSubstrByWidth(this.title.getString(), w), x, this.panelY + (this.compact ? 6 : 13), TellusUi.TEXT, false);
      if (this.compact) {
         graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.media.youtube_note").getString(), w), x, this.panelY + 19, TellusUi.MUTED, false);
      } else {
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 1, Component.translatable("gui.tellus_minimap.media.youtube_step1")), x, this.panelY + 40, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 2, Component.translatable("gui.tellus_minimap.media.youtube_step2")), x, this.panelY + 58, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.setup.step", 3, Component.translatable("gui.tellus_minimap.media.youtube_step3")), x, this.panelY + 76, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable("gui.tellus_minimap.media.youtube_note").getString(), w), x, this.panelY + 89, TellusUi.MUTED, false);
      }
      if (this.feedback != null) graphics.drawString(this.font, this.font.plainSubstrByWidth(this.feedback.getString(), w), x, this.footerY - 13, TellusUi.MUTED, false);
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
