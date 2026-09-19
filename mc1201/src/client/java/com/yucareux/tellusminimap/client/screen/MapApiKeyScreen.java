package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.map.MapApiKeyStore;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Local API-key editor. JVM -D properties remain authoritative and are never exposed in this UI. */
public final class MapApiKeyScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private final Screen parent;
   private final MapTileProvider provider;
   private EditBox keyField;
   private int panelX;
   private int panelY;
   private int panelWidth;
   private int panelHeight;
   private Component saveError;

   public MapApiKeyScreen(Screen parent, MapTileProvider provider) {
      super(Component.translatable("gui.tellus_minimap.map.api_key.title", provider == null ? "" : provider.name()));
      this.parent = parent;
      this.provider = provider;
   }

   @Override
   protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(470, Math.max(280, this.width - 30));
      this.panelHeight = 176;
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = Math.max(18, this.height / 2 - this.panelHeight / 2);
      int x = this.panelX + 20;
      int fieldWidth = this.panelWidth - 40;
      int fieldY = this.panelY + 72;
      this.keyField = new EditBox(this.font, x, fieldY, fieldWidth, 20, Component.translatable("gui.tellus_minimap.map.api_key.field"));
      this.keyField.setMaxLength(2048);
      this.keyField.setValue(this.provider == null ? "" : MapApiKeyStore.localValue(this.provider.apiKeyConfigName()));
      this.keyField.setHint(Component.translatable("gui.tellus_minimap.map.api_key.field"));
      this.addRenderableWidget(this.keyField);

      int gap = 6;
      int buttonWidth = Math.max(70, (fieldWidth - gap * 2) / 3);
      int buttonY = this.panelY + this.panelHeight - 32;
      this.addRenderableWidget(TellusButton.primary(x, buttonY, buttonWidth, 22, Component.translatable("gui.tellus_minimap.map.api_key.save"), b -> this.save()));
      this.addRenderableWidget(new TellusButton(x + buttonWidth + gap, buttonY, buttonWidth, 22, Component.translatable("gui.tellus_minimap.map.api_key.clear"), b -> this.clearLocal(), TellusButton.Style.DANGER));
      this.addRenderableWidget(TellusButton.ghost(x + (buttonWidth + gap) * 2, buttonY, buttonWidth, 22, CommonComponents.GUI_CANCEL, b -> this.onClose()));
      this.setInitialFocus(this.keyField);
   }

   private void save() {
      this.saveError = null;
      try {
         if (this.provider != null) {
            MapApiKeyStore.setLocal(this.provider.apiKeyConfigName(), this.keyField == null ? "" : this.keyField.getValue());
            DataSourceDiagnostics.get().clearMatching(DataSourceKind.MAP_TILES, this.provider.id() + ":");
         }
         this.onClose();
      } catch (MapApiKeyStore.PersistenceException failure) {
         this.saveError = Component.translatable("gui.tellus_minimap.map.api_key.save_failed");
      }
   }

   private void clearLocal() {
      this.saveError = null;
      try {
         if (this.provider != null) {
            MapApiKeyStore.clearLocal(this.provider.apiKeyConfigName());
            DataSourceDiagnostics.get().clearMatching(DataSourceKind.MAP_TILES, this.provider.id() + ":");
         }
         if (this.keyField != null) this.keyField.setValue("");
      } catch (MapApiKeyStore.PersistenceException failure) {
         this.saveError = Component.translatable("gui.tellus_minimap.map.api_key.save_failed");
      }
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      graphics.drawCenteredString(this.font, this.title, this.width / 2, this.panelY + 14, TellusUi.TEXT);
      if (this.provider != null) {
         Component storage = MapApiKeyStore.systemOverride(this.provider.apiKeyConfigName())
            ? Component.translatable("gui.tellus_minimap.map.api_key.jvm_override")
            : Component.translatable("gui.tellus_minimap.map.api_key.local_notice");
         graphics.drawString(this.font, storage, this.panelX + 20, this.panelY + 42, TellusUi.SECONDARY, false);
         graphics.drawString(this.font, Component.literal(this.provider.apiKeyConfigName()), this.panelX + 20, this.panelY + 55, TellusUi.MUTED, false);
      }
      if (this.saveError != null) {
         graphics.drawCenteredString(this.font, this.saveError, this.width / 2, this.panelY + 103, 0xFFFF7777);
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }
}
