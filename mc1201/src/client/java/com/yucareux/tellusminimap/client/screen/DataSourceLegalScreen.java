package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** In-product legal/source behavior summary. Full URLs and attribution notes also ship in docs/DATA_SOURCES_AND_LICENSES.md. */
public final class DataSourceLegalScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private final Screen parent;
   private int panelX, panelY, panelWidth, panelHeight;

   public DataSourceLegalScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.legal.title"));
      this.parent = parent;
   }

   @Override protected void init() {
      this.panelWidth = Math.min(640, Math.max(120, this.width - 8));
      this.panelHeight = Math.min(360, Math.max(100, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      int bw = Math.min(170, this.panelWidth - 20);
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - bw / 2, this.panelY + this.panelHeight - 27, bw, 20,
         Component.translatable("gui.done"), b -> this.onClose()));
   }

   @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 12, w = this.panelWidth - 24;
      graphics.drawString(this.font, this.title, x, this.panelY + 11, TellusUi.TEXT, false);
      int y = this.panelY + 34;
      String[] keys = {
         "gui.tellus_minimap.legal.place_names", "gui.tellus_minimap.legal.baidu", "gui.tellus_minimap.legal.bilibili",
         "gui.tellus_minimap.legal.youtube", "gui.tellus_minimap.legal.wikimedia", "gui.tellus_minimap.legal.osm"
      };
      for (String key : keys) {
         for (var line : this.font.split(Component.translatable(key), w)) {
            if (y > this.panelY + this.panelHeight - 42) break;
            graphics.drawString(this.font, line, x, y, TellusUi.SECONDARY, false);
            y += 10;
         }
         y += 5;
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override public void onClose() { if (this.minecraft != null) this.minecraft.setScreen(this.parent); }
}
