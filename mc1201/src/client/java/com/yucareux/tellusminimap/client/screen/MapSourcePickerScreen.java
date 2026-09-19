package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.map.ClientMapSourceState;
import com.yucareux.tellusminimap.client.map.MapApiKeyStore;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.client.map.MapTileProviders;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceHealthSnapshot;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Scrollable map-source chooser. Provider health is secondary information, not a competing toolbar. */
public final class MapSourcePickerScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final int ROW_HEIGHT = 24;
   private static final Set<String> COMMON_GLOBAL_IDS = Set.of(
      "osm_standard", "opentopomap_terrain", "esri_world_imagery",
      "yandex_map", "2gis_map", "here_global", "tomtom_global"
   );
   private final Screen parent;
   private final List<MapTileProvider> providers;
   private final List<RowEntry> rows;
   private int scrollRow;
   private int visibleRows;
   private int panelX;
   private int panelY;
   private int panelWidth;
   private int panelHeight;

   public MapSourcePickerScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.map.source_manager"));
      this.parent = parent;
      this.providers = List.copyOf(MapTileProviders.all());
      this.rows = buildRows(this.providers);
   }

   @Override
   protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(520, Math.max(280, this.width - 28));
      this.panelHeight = Math.max(150, Math.min(380, this.height - 12));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.visibleRows = Math.max(1, (this.panelHeight - 92) / ROW_HEIGHT);
      this.scrollRow = Mth.clamp(this.scrollRow, 0, Math.max(0, this.rows.size() - this.visibleRows));

      int x = this.panelX + 16;
      int listWidth = this.panelWidth - 32;
      int y = this.panelY + 50;
      int last = Math.min(this.rows.size(), this.scrollRow + this.visibleRows);
      for (int i = this.scrollRow; i < last; i++) {
         RowEntry entry = this.rows.get(i);
         MapTileProvider provider = entry.provider();
         if (provider == null) continue;
         boolean keyed = provider.requiresApiKey();
         int keyWidth = keyed ? 86 : 0;
         int gap = keyed ? 5 : 0;
         int sourceWidth = listWidth - keyWidth - gap;
         int rowY = y + (i - this.scrollRow) * ROW_HEIGHT;
         TellusButton source = this.addRenderableWidget(TellusButton.surface(x, rowY, sourceWidth, 20, this.providerLabel(provider), b -> this.select(provider)));
         source.active = provider.configured();
         if (keyed) {
            this.addRenderableWidget(TellusButton.ghost(x + sourceWidth + gap, rowY, keyWidth, 20, this.keyLabel(provider), b -> this.editKey(provider)));
         }
      }

      int doneW = Math.min(180, this.panelWidth - 32);
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - doneW / 2, this.panelY + this.panelHeight - 29, doneW, 22, CommonComponents.GUI_DONE, b -> this.onClose()));
   }

   private Component providerLabel(MapTileProvider provider) {
      boolean selected = provider.id().equals(ClientMapSourceState.selectedId());
      Component health = provider.configured() ? this.healthLabel(provider) : Component.translatable("gui.tellus_minimap.health.auth_required");
      return Component.literal(selected ? "✓ " : "").append(Component.literal(provider.name() + "  ·  ")).append(health);
   }

   private Component healthLabel(MapTileProvider provider) {
      DataSourceHealthSnapshot snapshot = DataSourceDiagnostics.get().health(DataSourceKind.MAP_TILES, provider.id() + ":");
      return Component.translatable("gui.tellus_minimap.health." + snapshot.health().name().toLowerCase(Locale.ROOT));
   }

   private Component keyLabel(MapTileProvider provider) {
      return switch (MapApiKeyStore.source(provider.apiKeyConfigName())) {
         case SYSTEM_PROPERTY -> Component.translatable("gui.tellus_minimap.map.api_key.jvm");
         case LOCAL_CONFIG -> Component.translatable("gui.tellus_minimap.map.api_key.edit");
         case NONE -> Component.translatable("gui.tellus_minimap.map.api_key.set");
      };
   }

   private void select(MapTileProvider provider) {
      if (!provider.configured()) return;
      DataSourceDiagnostics.get().clearMatching(DataSourceKind.MAP_TILES, provider.id() + ":");
      ClientMapSourceState.setSelectedId(provider.id());
      this.init();
   }

   private void editKey(MapTileProvider provider) {
      if (this.minecraft != null) this.minecraft.setScreen(new MapApiKeyScreen(this, provider));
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
      if (mouseX < this.panelX || mouseX > this.panelX + this.panelWidth || mouseY < this.panelY || mouseY > this.panelY + this.panelHeight) return false;
      int max = Math.max(0, this.rows.size() - this.visibleRows);
      int next = Mth.clamp(this.scrollRow - (int)Math.signum(amount), 0, max);
      if (next == this.scrollRow) return false;
      this.scrollRow = next;
      this.init();
      return true;
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      graphics.drawString(this.font, this.title, this.panelX + 16, this.panelY + 14, TellusUi.TEXT, false);
      graphics.drawString(this.font, ClientMapSourceState.displayName(), this.panelX + 16, this.panelY + 29,
         ClientMapSourceState.fallbackActive() ? TellusUi.WARNING : TellusUi.SECONDARY, false);
      int listY = this.panelY + 50;
      int last = Math.min(this.rows.size(), this.scrollRow + this.visibleRows);
      for (int i = this.scrollRow; i < last; i++) {
         RowEntry entry = this.rows.get(i);
         if (!entry.sectionKey().isBlank()) {
            graphics.drawString(this.font, Component.translatable(entry.sectionKey()), this.panelX + 17,
               listY + (i - this.scrollRow) * ROW_HEIGHT + 6, TellusUi.MUTED, false);
         }
      }
      if (this.rows.size() > this.visibleRows) {
         int trackTop = this.panelY + 50;
         int trackH = this.visibleRows * ROW_HEIGHT - 4;
         int thumbH = Math.max(18, trackH * this.visibleRows / this.rows.size());
         int maxRow = Math.max(1, this.rows.size() - this.visibleRows);
         int travel = Math.max(0, trackH - thumbH);
         int thumbY = trackTop + Math.round(travel * (this.scrollRow / (float)maxRow));
         graphics.fill(this.panelX + this.panelWidth - 8, trackTop, this.panelX + this.panelWidth - 6, trackTop + trackH, 0x443E4A58);
         graphics.fill(this.panelX + this.panelWidth - 8, thumbY, this.panelX + this.panelWidth - 6, thumbY + thumbH, TellusUi.MUTED);
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   private static List<RowEntry> buildRows(List<MapTileProvider> providers) {
      List<RowEntry> rows = new ArrayList<>();
      rows.add(RowEntry.section("gui.tellus_minimap.map.source_group.common"));
      for (MapTileProvider provider : providers) {
         if (COMMON_GLOBAL_IDS.contains(provider.id())) rows.add(RowEntry.provider(provider));
      }
      rows.add(RowEntry.section("gui.tellus_minimap.map.source_group.regional"));
      for (MapTileProvider provider : providers) {
         if (!COMMON_GLOBAL_IDS.contains(provider.id())) rows.add(RowEntry.provider(provider));
      }
      return List.copyOf(rows);
   }

   private record RowEntry(MapTileProvider provider, String sectionKey) {
      static RowEntry provider(MapTileProvider provider) { return new RowEntry(provider, ""); }
      static RowEntry section(String key) { return new RowEntry(null, key); }
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }
}
