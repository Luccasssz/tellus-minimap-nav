package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import java.net.URI;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Responsive expert editor for the optional custom reverse-geocoding endpoint. */
public final class GeocodingExpertSettingsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private final Screen parent;
   private EditBox endpoint;
   private String endpointDraft;
   private boolean draftLoaded;
   private int panelX, panelY, panelWidth, panelHeight;
   private int noteY, fieldY, amapY, footerY;
   private int innerX, innerWidth;
   private boolean compact;
   private Component saveError;

   public GeocodingExpertSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.geocoding_sources.expert_title"));
      this.parent = parent;
   }

   @Override
   protected void init() {
      if (this.endpoint != null) this.endpointDraft = this.endpoint.getValue();
      if (!this.draftLoaded) {
         this.endpointDraft = ClientConfig.configuredReverseGeocodeEndpoint();
         this.draftLoaded = true;
      }
      this.clearWidgets();

      this.panelWidth = Math.min(620, Math.max(120, this.width - 8));
      this.panelHeight = Math.min(224, Math.max(106, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 190 || this.panelWidth < 390;
      this.innerX = this.panelX + (this.compact ? 8 : 16);
      this.innerWidth = Math.max(40, this.panelWidth - (this.compact ? 16 : 32));

      int titleBottom = this.panelY + (this.compact ? 19 : 25);
      this.noteY = titleBottom + (this.compact ? 1 : 3);
      this.fieldY = this.noteY + (this.compact ? 16 : 27);
      int fieldH = this.compact ? 17 : 20;
      this.endpoint = new EditBox(this.font, this.innerX, this.fieldY, this.innerWidth, fieldH,
         Component.translatable("gui.tellus_minimap.geocoding_sources.endpoint"));
      this.endpoint.setMaxLength(4096);
      this.endpoint.setValue(this.endpointDraft == null ? "" : this.endpointDraft);
      this.endpoint.setHint(Component.translatable("gui.tellus_minimap.geocoding_sources.endpoint_hint"));
      this.addRenderableWidget(this.endpoint);

      this.amapY = this.fieldY + fieldH + (this.compact ? 4 : 10);
      Component amapStatus = Component.translatable(
         ClientConfig.configuredAMapWebKey().isBlank()
            ? "gui.tellus_minimap.geocoding_sources.amap_key_missing_short"
            : "gui.tellus_minimap.geocoding_sources.amap_key_configured_short"
      );
      int amapH = this.compact ? 17 : 20;
      this.addRenderableWidget(TellusButton.surface(this.innerX, this.amapY, this.innerWidth, amapH,
         Component.translatable("gui.tellus_minimap.geocoding_sources.amap_key_button", amapStatus), b -> {
            this.endpointDraft = this.endpoint == null ? "" : this.endpoint.getValue();
            if (this.minecraft != null) this.minecraft.setScreen(new AMapGeocodingKeyScreen(this));
         }));

      int footerH = this.compact ? 17 : 22;
      this.footerY = this.panelY + this.panelHeight - footerH - 5;
      int gap = this.compact ? 3 : 6;
      int bw = Math.max(28, (this.innerWidth - gap * 2) / 3);
      this.addRenderableWidget(TellusButton.primary(this.innerX, this.footerY, bw, footerH,
         Component.translatable("gui.tellus_minimap.geocoding_sources.save"), b -> this.save()));
      this.addRenderableWidget(TellusButton.surface(this.innerX + bw + gap, this.footerY, bw, footerH,
         Component.translatable("gui.tellus_minimap.geocoding_sources.defaults"), b -> this.defaults()));
      this.addRenderableWidget(TellusButton.ghost(this.innerX + (bw + gap) * 2, this.footerY, bw, footerH,
         CommonComponents.GUI_CANCEL, b -> this.onClose()));
      this.setInitialFocus(this.endpoint);
   }

   private void save() {
      this.saveError = null;
      String value = this.endpoint == null ? "" : this.endpoint.getValue().trim();
      if (!validEndpoint(value)) {
         this.saveError = Component.translatable("gui.tellus_minimap.geocoding_sources.invalid");
         return;
      }
      try {
         ClientConfig.saveReverseGeocodeEndpoint(value);
         this.endpointDraft = value;
         this.onClose();
      } catch (RuntimeException failure) {
         this.saveError = Component.translatable("gui.tellus_minimap.geocoding_sources.save_failed");
      }
   }

   private void defaults() {
      this.endpointDraft = "";
      if (this.endpoint != null) this.endpoint.setValue("");
   }

   private static boolean validEndpoint(String value) {
      if (value == null || value.isBlank()) return true;
      try {
         String candidate = value.trim().replace("{lat}", "0").replace("{lon}", "0").replace("{lang}", "en");
         URI uri = URI.create(candidate);
         return "https".equalsIgnoreCase(uri.getScheme())
            && uri.getHost() != null && !uri.getHost().isBlank()
            && uri.getUserInfo() == null && uri.getRawFragment() == null;
      } catch (RuntimeException invalid) {
         return false;
      }
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      String titleText = this.font.plainSubstrByWidth(this.title.getString(), Math.max(30, this.innerWidth));
      graphics.drawString(this.font, titleText, this.innerX, this.panelY + (this.compact ? 6 : 9), TellusUi.TEXT, false);
      Component note = Component.translatable(this.compact
         ? "gui.tellus_minimap.geocoding_sources.default_note_short"
         : "gui.tellus_minimap.geocoding_sources.default_note");
      graphics.drawString(this.font, this.font.plainSubstrByWidth(note.getString(), this.innerWidth),
         this.innerX, this.noteY, TellusUi.SECONDARY, false);

      if (!this.compact) {
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.geocoding_sources.endpoint_label"),
            this.innerX, this.fieldY - 11, TellusUi.MUTED, false);
         int helpY = this.amapY + 25;
         if (helpY < this.footerY - 20) {
            Component contract = Component.translatable("gui.tellus_minimap.geocoding_sources.contract");
            graphics.drawString(this.font, this.font.plainSubstrByWidth(contract.getString(), this.innerWidth),
               this.innerX, helpY, TellusUi.MUTED, false);
            Component fallback = Component.translatable("gui.tellus_minimap.geocoding_sources.fallback");
            graphics.drawString(this.font, this.font.plainSubstrByWidth(fallback.getString(), this.innerWidth),
               this.innerX, helpY + 12, TellusUi.MUTED, false);
         }
      }
      if (this.saveError != null) {
         int errorY = Math.max(this.amapY + 20, this.footerY - 12);
         String error = this.font.plainSubstrByWidth(this.saveError.getString(), this.innerWidth);
         graphics.drawCenteredString(this.font, error, this.width / 2, errorY, 0xFFFF7777);
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }
}
