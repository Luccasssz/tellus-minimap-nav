package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.map.ClientMapSourceState;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceEvent;
import com.yucareux.tellusminimap.diagnostics.DataSourceHealthSnapshot;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Read-only network/data diagnostics UI backed by the bounded diagnostics ring. */
public final class DataDiagnosticsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final int ROW_HEIGHT = 14;
   private final Screen parent;
   private int panelX;
   private int panelY;
   private int panelWidth;
   private int panelHeight;
   private int page;
   private int pageSize;
   private TellusButton previousPageButton;
   private TellusButton nextPageButton;

   public DataDiagnosticsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.diagnostics.title"));
      this.parent = parent;
   }

   @Override
   protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(680, Math.max(300, this.width - 24));
      this.panelHeight = Math.min(400, Math.max(150, this.height - 16));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = Math.max(4, this.height / 2 - this.panelHeight / 2);
      this.pageSize = Math.max(1, (this.panelHeight - 150) / ROW_HEIGHT);
      int footerY = this.panelY + this.panelHeight - 28;
      int x = this.panelX + 14;
      int width = this.panelWidth - 28;
      int gap = 5;
      int arrowWidth = 30;
      int actionWidth = Math.max(58, (width - arrowWidth * 2 - gap * 4) / 3);
      this.addRenderableWidget(TellusButton.surface(x, footerY, actionWidth, 20, Component.translatable("gui.tellus_minimap.diagnostics.clear"), b -> {
         DataSourceDiagnostics.get().clearMemory(); this.page = 0;
      }));
      this.addRenderableWidget(TellusButton.surface(x + actionWidth + gap, footerY, actionWidth, 20, Component.translatable("gui.tellus_minimap.cache.short"), b -> {
         if (this.minecraft != null) this.minecraft.setScreen(new CacheManagerScreen(this));
      }));
      int arrowsX = x + (actionWidth + gap) * 2;
      this.previousPageButton = this.addRenderableWidget(new TellusButton(arrowsX, footerY, arrowWidth, 20, Component.literal("Previous"), b -> {
         this.page = Math.max(0, this.page - 1);
         this.updatePaginationState();
      }, TellusButton.Style.SURFACE, TellusIcons.Glyph.CHEVRON_LEFT));
      this.nextPageButton = this.addRenderableWidget(new TellusButton(arrowsX + arrowWidth + gap, footerY, arrowWidth, 20, Component.literal("Next"), b -> {
         this.page = Math.min(this.pageCount() - 1, this.page + 1);
         this.updatePaginationState();
      }, TellusButton.Style.SURFACE, TellusIcons.Glyph.CHEVRON_RIGHT));
      int doneX = arrowsX + arrowWidth * 2 + gap * 2;
      this.addRenderableWidget(TellusButton.primary(doneX, footerY, this.panelX + this.panelWidth - 14 - doneX, 20, Component.translatable("gui.done"), b -> this.onClose()));
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      graphics.drawCenteredString(this.font, this.title, this.width / 2, this.panelY + 12, TellusUi.TEXT);

      DataSourceHealthSnapshot health = ClientMapSourceState.selectedHealth();
      String healthName = health.health().name().toLowerCase(Locale.ROOT);
      graphics.drawString(this.font,
         Component.translatable("gui.tellus_minimap.diagnostics.selected_source", ClientMapSourceState.selectedProvider().name()),
         this.panelX + 14, this.panelY + 34, 0xFFE7EBF0, false);
      graphics.drawString(this.font,
         Component.translatable("gui.tellus_minimap.diagnostics.health", Component.translatable("gui.tellus_minimap.health." + healthName), health.recentFailures()),
         this.panelX + 14, this.panelY + 48, healthColor(health), false);
      DataSourceHealthSnapshot searchHealth = DataSourceDiagnostics.get().health(DataSourceKind.GEOCODING, "");
      DataSourceHealthSnapshot locationHealth = DataSourceDiagnostics.get().health(DataSourceKind.REVERSE_GEOCODING, "");
      drawHealthLine(graphics, Component.translatable("gui.tellus_minimap.diagnostics.search"), searchHealth, this.panelY + 62);
      drawHealthLine(graphics, Component.translatable("gui.tellus_minimap.diagnostics.location"), locationHealth, this.panelY + 76);
      graphics.drawString(this.font,
         Component.translatable("gui.tellus_minimap.diagnostics.log", shorten(DataSourceDiagnostics.get().logFile().toString(), Math.max(30, (this.panelWidth - 28) / 6))),
         this.panelX + 14, this.panelY + 90, 0xFF9DA7B4, false);

      List<DataSourceEvent> events = newestFirst(DataSourceDiagnostics.get().snapshot());
      int pageCount = Math.max(1, (events.size() + this.pageSize - 1) / this.pageSize);
      this.page = Math.max(0, Math.min(this.page, pageCount - 1));
      this.updatePaginationState(pageCount);
      int start = this.page * this.pageSize;
      int end = Math.min(events.size(), start + this.pageSize);
      int y = this.panelY + 112;
      if (events.isEmpty()) {
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.diagnostics.empty"), this.panelX + 14, y, 0xFF9DA7B4, false);
      } else {
         for (int i = start; i < end; i++) {
            DataSourceEvent event = events.get(i);
            String line = String.format(Locale.ROOT, "%s  %s/%s  %s%s", event.outcome(), event.source(), event.operation(),
               event.httpStatus() > 0 ? "HTTP " + event.httpStatus() + "  " : "", event.subject());
            graphics.drawString(this.font, shorten(line, Math.max(32, (this.panelWidth - 28) / 6)), this.panelX + 14, y, outcomeColor(event), false);
            y += ROW_HEIGHT;
         }
      }
      graphics.drawCenteredString(this.font, Component.literal((this.page + 1) + " / " + pageCount), this.width / 2, this.panelY + this.panelHeight - 42, 0xFF9DA7B4);
      super.render(graphics, mouseX, mouseY, delta);
   }


   private int pageCount() {
      int size = DataSourceDiagnostics.get().snapshot().size();
      return Math.max(1, (size + this.pageSize - 1) / this.pageSize);
   }

   private void updatePaginationState() {
      this.updatePaginationState(this.pageCount());
   }

   private void updatePaginationState(int pageCount) {
      int safePageCount = Math.max(1, pageCount);
      this.page = Math.max(0, Math.min(this.page, safePageCount - 1));
      if (this.previousPageButton != null) this.previousPageButton.active = this.page > 0;
      if (this.nextPageButton != null) this.nextPageButton.active = this.page + 1 < safePageCount;
   }

   private void drawHealthLine(GuiGraphics graphics, Component label, DataSourceHealthSnapshot health, int y) {
      String healthName = health.health().name().toLowerCase(Locale.ROOT);
      Component state = Component.translatable("gui.tellus_minimap.health." + healthName);
      graphics.drawString(this.font,
         Component.translatable("gui.tellus_minimap.diagnostics.channel_health", label, state, health.recentFailures()),
         this.panelX + 14, y, healthColor(health), false);
   }

   private static List<DataSourceEvent> newestFirst(List<DataSourceEvent> events) {
      List<DataSourceEvent> copy = new ArrayList<>(events);
      Collections.reverse(copy);
      return copy;
   }

   private static int healthColor(DataSourceHealthSnapshot health) {
      return switch (health.health()) {
         case HEALTHY -> 0xFF8DD69B;
         case UNKNOWN -> TellusUi.SECONDARY;
         case DEGRADED, RATE_LIMITED -> 0xFFE1C16E;
         case UNAVAILABLE, AUTH_REQUIRED -> 0xFFE08A8A;
      };
   }

   private static int outcomeColor(DataSourceEvent event) {
      return switch (event.outcome()) {
         case SUCCESS, CACHE_HIT -> 0xFFB7D7BE;
         case STARTED, CACHE_MISS, CANCELLED -> 0xFF9DA7B4;
         default -> 0xFFE2AAAA;
      };
   }

   private static String shorten(String value, int max) {
      String safe = value == null ? "" : value;
      int limit = Math.max(8, max);
      return safe.length() <= limit ? safe : safe.substring(0, limit - 1) + "…";
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }
}
