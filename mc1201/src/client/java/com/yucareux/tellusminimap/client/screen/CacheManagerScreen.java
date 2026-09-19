package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.atlas.AtlasSession;
import com.yucareux.tellusminimap.client.atlas.GeoKnowledgeService;
import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.geo.ClientLocationLabelManager;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.client.widget.map.AtlasSearchGeocoder;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapTileCache;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Memory/disk cache inspector, including Phase49 successful-result caches. */
public final class CacheManagerScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private final Screen parent;
   private SlippyMapTileCache.DiskCacheStats diskStats = new SlippyMapTileCache.DiskCacheStats(0L, 0L, 0L);
   private CompletableFuture<SlippyMapTileCache.DiskCacheStats> pending;
   private String status = "";
   private int panelX, panelY, panelWidth, panelHeight;
   private boolean compact;

   public CacheManagerScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.cache.title"));
      this.parent = parent;
   }

   @Override
   protected void init() {
      this.clearWidgets();
      this.panelWidth = Math.min(580, Math.max(120, this.width - 8));
      this.panelHeight = Math.min(278, Math.max(108, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 225 || this.panelWidth < 390;

      int x = this.panelX + 10;
      int usable = this.panelWidth - 20;
      int gap = this.compact ? 3 : 6;
      int buttonH = this.compact ? 18 : 22;
      int doneH = this.compact ? 17 : 22;
      int doneY = this.panelY + this.panelHeight - doneH - 5;
      int actionBottom = doneY - gap;
      int secondY = actionBottom - buttonH;
      int firstY = secondY - gap - buttonH;
      int half = Math.max(35, (usable - gap) / 2);

      this.addRenderableWidget(TellusButton.surface(x, firstY, half, buttonH,
         Component.translatable("gui.tellus_minimap.cache.clear_memory"), b -> {
            SlippyMapTileCache.clearMemoryCaches();
            AtlasSession.get().clearSession();
            this.status = "memory";
         }));
      this.addRenderableWidget(TellusButton.surface(x + half + gap, firstY, half, buttonH,
         Component.translatable("gui.tellus_minimap.cache.prune"), b -> this.run(SlippyMapTileCache.pruneDiskCacheAsync(), "prune")));
      this.addRenderableWidget(new TellusButton(x, secondY, half, buttonH,
         Component.translatable("gui.tellus_minimap.cache.clear_disk"), b -> this.run(SlippyMapTileCache.clearDiskCacheAsync(), "clear"), TellusButton.Style.DANGER));
      this.addRenderableWidget(new TellusButton(x + half + gap, secondY, half, buttonH,
         Component.translatable("gui.tellus_minimap.cache.clear_recent"), b -> this.clearRecentData(), TellusButton.Style.DANGER));

      int doneW = Math.min(160, Math.max(70, usable));
      this.addRenderableWidget(TellusButton.primary(this.width / 2 - doneW / 2, doneY, doneW, doneH,
         Component.translatable("gui.done"), b -> this.onClose()));
      this.run(SlippyMapTileCache.diskStatsAsync(), "scan");
   }

   private void clearRecentData() {
      ClientLocationLabelManager.clearPersistentPlaceCache();
      AtlasSearchGeocoder.clearSearchHistory();
      GeoKnowledgeService.get().clearPersistentCache();
      AtlasSession.get().clearSession();
      this.status = "recent";
   }

   private void run(CompletableFuture<SlippyMapTileCache.DiskCacheStats> future, String operation) {
      if (this.pending != null && !this.pending.isDone()) return;
      this.pending = future;
      this.status = operation;
   }

   @Override
   public void tick() {
      super.tick();
      CompletableFuture<SlippyMapTileCache.DiskCacheStats> future = this.pending;
      if (future == null || !future.isDone()) return;
      try {
         this.diskStats = future.join();
         this.status = "done";
      } catch (RuntimeException error) {
         this.status = "error";
      }
      this.pending = null;
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10;
      int w = this.panelWidth - 20;
      graphics.drawString(this.font, this.font.plainSubstrByWidth(this.title.getString(), w), x, this.panelY + (this.compact ? 6 : 13), TellusUi.TEXT, false);

      List<SlippyMapTileCache.CacheStats> memory = SlippyMapTileCache.sharedStats();
      long cachedTiles = memory.stream().mapToLong(SlippyMapTileCache.CacheStats::cachedTiles).sum();
      long loading = memory.stream().mapToLong(SlippyMapTileCache.CacheStats::loadingTiles).sum();
      long failed = memory.stream().mapToLong(SlippyMapTileCache.CacheStats::failedTiles).sum();
      long cpu = memory.stream().mapToLong(SlippyMapTileCache.CacheStats::estimatedCpuBytes).sum();
      long gpu = memory.stream().mapToLong(SlippyMapTileCache.CacheStats::estimatedGpuBytes).sum();
      long hits = memory.stream().mapToLong(SlippyMapTileCache.CacheStats::cacheHits).sum();
      long misses = memory.stream().mapToLong(SlippyMapTileCache.CacheStats::cacheMisses).sum();
      double hitRate = hits + misses == 0 ? 0.0 : (double)hits / (hits + misses);

      int y = this.panelY + (this.compact ? 22 : 39);
      int line = this.compact ? 12 : 15;
      graphics.drawString(this.font, this.fit(Component.translatable("gui.tellus_minimap.cache.memory", cachedTiles, loading, failed), w), x, y, TellusUi.TEXT, false); y += line;
      if (!this.compact || this.panelHeight >= 160) {
         graphics.drawString(this.font, this.fit(Component.translatable("gui.tellus_minimap.cache.memory_bytes", formatBytes(cpu), formatBytes(gpu)), w), x, y, TellusUi.SECONDARY, false); y += line;
         graphics.drawString(this.font, this.fit(Component.translatable("gui.tellus_minimap.cache.hit_rate", String.format(Locale.ROOT, "%.1f%%", hitRate * 100.0)), w), x, y, TellusUi.SECONDARY, false); y += line;
      }
      graphics.drawString(this.font, this.fit(Component.translatable("gui.tellus_minimap.cache.disk", this.diskStats.tileFiles(), this.diskStats.metadataFiles(), formatBytes(this.diskStats.bytes())), w), x, y, TellusUi.TEXT, false); y += line;
      if (!this.compact && y + line < this.panelY + this.panelHeight - 82) {
         graphics.drawString(this.font, this.fit(Component.literal(SlippyMapTileCache.diskCacheRoot().toString()), w), x, y, TellusUi.MUTED, false); y += line;
      }

      int places = ClientLocationLabelManager.persistentPlaceCacheEntries();
      int searches = AtlasSearchGeocoder.searchHistoryEntries();
      int articles = GeoKnowledgeService.get().persistentCacheEntries();
      if (y + 10 < this.panelY + this.panelHeight - (this.compact ? 52 : 76)) {
         graphics.drawString(this.font, this.fit(Component.translatable("gui.tellus_minimap.cache.recent", places, searches, articles), w), x, y, TellusUi.SECONDARY, false);
         y += line;
      }

      if (y + 10 < this.panelY + this.panelHeight - (this.compact ? 44 : 66)) {
         Component state = this.statusComponent();
         if (state != null) graphics.drawString(this.font, this.fit(state, w), x, y, "error".equals(this.status) ? TellusUi.ERROR : TellusUi.MUTED, false);
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   private Component statusComponent() {
      if (this.pending != null) return Component.translatable("gui.tellus_minimap.cache.working");
      if ("error".equals(this.status)) return Component.translatable("gui.tellus_minimap.cache.error");
      if ("recent".equals(this.status)) return Component.translatable("gui.tellus_minimap.cache.clear_recent_done");
      if ("memory".equals(this.status)) return Component.translatable("gui.tellus_minimap.cache.clear_memory_done");
      return null;
   }

   private String fit(Component component, int width) {
      return this.font.plainSubstrByWidth(component == null ? "" : component.getString(), Math.max(20, width));
   }

   private static String formatBytes(long bytes) {
      double value = Math.max(0L, bytes);
      String[] units = {"B", "KiB", "MiB", "GiB"};
      int index = 0;
      while (value >= 1024.0 && index + 1 < units.length) { value /= 1024.0; index++; }
      return index == 0 ? String.format(Locale.ROOT, "%.0f %s", value, units[index]) : String.format(Locale.ROOT, "%.1f %s", value, units[index]);
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }
}
