package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.map.ClientMapSourceState;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Technical settings are intentionally separated from everyday minimap controls. */
public final class AdvancedSettingsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final int ROW_HEIGHT = 30;
   private static final int CONTENT_HEIGHT = 208;

   private final Screen parent;
   private int panelX;
   private int panelY;
   private int panelWidth;
   private int panelHeight;
   private int contentTop;
   private int contentBottom;
   private int scroll;
   private int maxScroll;

   public AdvancedSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.advanced.title"));
      this.parent = parent;
   }

   @Override
   protected void init() {
      this.panelWidth = Math.min(520, Math.max(292, this.width - 24));
      this.panelHeight = Math.max(160, Math.min(300, this.height - 12));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.contentTop = this.panelY + 38;
      this.contentBottom = this.panelY + this.panelHeight - 38;
      this.maxScroll = Math.max(0, CONTENT_HEIGHT - Math.max(1, this.contentBottom - this.contentTop));
      this.scroll = Mth.clamp(this.scroll, 0, this.maxScroll);
      this.rebuildButtons();
   }

   private void rebuildButtons() {
      this.clearWidgets();
      int x = this.panelX + this.panelWidth - 116;
      int w = 98;
      this.addArrow(20, x, w, () -> new MapSourcePickerScreen(this));
      this.addArrow(50, x, w, () -> new GeocodingSourceSettingsScreen(this));
      this.addArrow(80, x, w, () -> new KnowledgeSourceSettingsScreen(this));
      this.addArrow(110, x, w, () -> new CacheManagerScreen(this));
      this.addArrow(170, x, w, () -> new DataDiagnosticsScreen(this));

      int doneW = Math.min(180, this.panelWidth - 36);
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - doneW / 2, this.panelY + this.panelHeight - 30, doneW, 22,
         Component.translatable("gui.done"), b -> this.onClose()));
   }

   private void addArrow(int virtualY, int x, int width, java.util.function.Supplier<Screen> screen) {
      int y = this.contentTop + virtualY - this.scroll;
      if (y + ROW_HEIGHT <= this.contentTop || y >= this.contentBottom) return;
      this.addRenderableWidget(new TellusButton(x, y + 3, width, 22, Component.empty(), b -> {
         if (this.minecraft != null) this.minecraft.setScreen(screen.get());
      }, TellusButton.Style.SURFACE, TellusIcons.Glyph.CHEVRON_RIGHT));
   }

   /** Minecraft 1.20.1 scroll signature. */
   public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
      return this.handleScroll(mouseX, mouseY, amount);
   }

   /** Minecraft 1.21.1 scroll signature. */
   public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
      return this.handleScroll(mouseX, mouseY, verticalAmount);
   }

   private boolean handleScroll(double mouseX, double mouseY, double amount) {
      if (this.maxScroll <= 0 || mouseX < this.panelX || mouseX > this.panelX + this.panelWidth
         || mouseY < this.contentTop || mouseY > this.contentBottom) return false;
      int next = Mth.clamp(this.scroll - (int)Math.signum(amount) * ROW_HEIGHT, 0, this.maxScroll);
      if (next == this.scroll) return false;
      this.scroll = next;
      this.rebuildButtons();
      return true;
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      graphics.drawString(this.font, this.title, this.panelX + 18, this.panelY + 14, TellusUi.TEXT, false);

      graphics.enableScissor(this.panelX + 1, this.contentTop, this.panelX + this.panelWidth - 1, this.contentBottom);
      this.section(graphics, 0, Component.translatable("gui.tellus_minimap.advanced.section.data"));
      this.row(graphics, 20, Component.translatable("gui.tellus_minimap.advanced.map_source"), ClientMapSourceState.displayName().getString());
      this.row(graphics, 50, Component.translatable("gui.tellus_minimap.advanced.place_data"), "");
      this.row(graphics, 80, Component.translatable("gui.tellus_minimap.advanced.knowledge_data"), "");
      this.row(graphics, 110, Component.translatable("gui.tellus_minimap.advanced.storage"), "");
      this.section(graphics, 150, Component.translatable("gui.tellus_minimap.advanced.section.developer"));
      this.row(graphics, 170, Component.translatable("gui.tellus_minimap.advanced.diagnostics"), "");
      graphics.disableScissor();
      super.render(graphics, mouseX, mouseY, delta);
   }

   private void section(GuiGraphics graphics, int virtualY, Component label) {
      int y = this.contentTop + virtualY - this.scroll;
      if (y + 18 <= this.contentTop || y >= this.contentBottom) return;
      TellusUi.sectionLabel(graphics, this.font, label, this.panelX + 18, y + 4);
   }

   private void row(GuiGraphics graphics, int virtualY, Component label, String detail) {
      int y = this.contentTop + virtualY - this.scroll;
      if (y + ROW_HEIGHT <= this.contentTop || y >= this.contentBottom) return;
      graphics.drawString(this.font, label, this.panelX + 18, y + 9, TellusUi.TEXT, false);
      if (detail != null && !detail.isBlank()) {
         int maxWidth = Math.max(30, this.panelWidth - 260);
         String fitted = this.font.plainSubstrByWidth(detail, maxWidth);
         graphics.drawString(this.font, fitted, this.panelX + this.panelWidth - 128 - this.font.width(fitted), y + 9, TellusUi.SECONDARY, false);
      }
      TellusUi.divider(graphics, this.panelX + 18, y + ROW_HEIGHT - 1, this.panelWidth - 36);
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }
}
