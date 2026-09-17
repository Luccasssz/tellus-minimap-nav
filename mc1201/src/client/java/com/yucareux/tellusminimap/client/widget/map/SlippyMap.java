package com.yucareux.tellusminimap.client.widget.map;

import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.client.map.MapTileProviders;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

public class SlippyMap {
   public static final int TILE_SIZE = 256;
   public static final int MIN_ZOOM = 3;
   public static final int MAX_ZOOM = 19;
   private int width;
   private static final Comparator<SlippyMapTilePos> TILE_ZOOM_ORDER = Comparator.comparingInt(SlippyMapTilePos::getZoom);
   private int height;
   private final SlippyMap.Camera camera;
   private final List<SlippyMapTilePos> visibleTileCache = new ArrayList<>();
   private final LinkedHashSet<SlippyMapTilePos> cascadeScratch = new LinkedHashSet<>();
   private final List<SlippyMapTilePos> cascadeResult = new ArrayList<>();
   private int cachedVisibleMinX = Integer.MIN_VALUE;
   private int cachedVisibleMinY = Integer.MIN_VALUE;
   private int cachedVisibleMaxX = Integer.MIN_VALUE;
   private int cachedVisibleMaxY = Integer.MIN_VALUE;
   private int cachedVisibleZoom = Integer.MIN_VALUE;
   private SlippyMapTileCache cache;

   public SlippyMap(int width, int height) {
      this(width, height, MapTileProviders.DEFAULT);
   }

   public SlippyMap(int width, int height, MapTileProvider provider) {
      this(width, height, new SlippyMapTileCache(provider));
   }

   public SlippyMap(int width, int height, SlippyMapTileCache cache) {
      this.width = width;
      this.height = height;
      this.cache = Objects.requireNonNull(cache, "cache");
      int scale = guiScale();
      this.camera = new SlippyMap.Camera(new SlippyMapPoint(0.0, 0.0), width * scale, height * scale, this.getMinZoom());
   }

   public MapTileProvider getProvider() {
      return this.cache.getProvider();
   }

   public void setProvider(MapTileProvider provider) {
      MapTileProvider nextProvider = Objects.requireNonNullElse(provider, MapTileProviders.DEFAULT);
      if (this.getProvider().equals(nextProvider)) {
         return;
      }

      // Preserve the geographic center across provider-coordinate-system changes and zoom-range
      // clamping. Merely swapping the cache while keeping raw pixels can shift the viewed location.
      SlippyMapPoint center = this.getCenterWgs84();
      int requestedZoom = this.camera.getZoom();
      SlippyMapTileCache oldCache = this.cache;
      this.cache = new SlippyMapTileCache(nextProvider);
      oldCache.shutdown();
      this.invalidateVisibleTileCache();
      this.focus(center.getLatitude(), center.getLongitude(), requestedZoom);
   }

   public SlippyMapPoint toProviderPoint(SlippyMapPoint wgs84Point) {
      return CoordinateAdapters.toProviderPoint(wgs84Point, this.getProvider());
   }

   public SlippyMapPoint toWgs84Point(SlippyMapPoint providerPoint) {
      return CoordinateAdapters.fromProviderPoint(providerPoint, this.getProvider());
   }

   public SlippyMapTile getTile(SlippyMapTilePos pos) {
      if (pos == null) return null;
      int size = 1 << pos.getZoom();
      if (pos.getY() < 0 || pos.getY() >= size) return null;
      int wrappedX = Math.floorMod(pos.getX(), size);
      return this.cache.getTile(new SlippyMapTilePos(wrappedX, pos.getY(), pos.getZoom()));
   }

   public void update(float partialTicks) {
      this.refreshCacheConfigurationIfNeeded();
      this.camera.update(partialTicks);
      int worldPixels = TILE_SIZE * (1 << this.camera.getZoom());
      this.camera.wrapHorizontal(worldPixels);
      this.camera.clampVertical(worldPixels, this.height * guiScale());
   }

   public SlippyMapTileCache.CacheStats cacheStats() {
      return this.cache.stats();
   }

   public void focus(double latitude, double longitude, int zoom) {
      this.focus(latitude, longitude, zoom, 0, 0);
   }

   /**
    * Focus a geographic point while placing it at an offset from the visual viewport center.
    * Negative X is useful when a right-side inspector is open because the selected place remains
    * centered in the unobscured map area instead of underneath the inspector.
    */
   public void focus(double latitude, double longitude, int zoom, int screenOffsetX, int screenOffsetY) {
      int scale = guiScale();
      int clampedZoom = Mth.clamp(zoom, this.getMinZoom(), this.getMaxZoom());
      SlippyMapPoint point = CoordinateAdapters.toProviderPoint(latitude, longitude, this.getProvider());
      this.camera.focus(
         point.getX(clampedZoom), point.getY(clampedZoom), clampedZoom,
         this.width * scale, this.height * scale,
         screenOffsetX * scale, screenOffsetY * scale,
         this.getMinZoom(), this.getMaxZoom()
      );
   }


   /** Resize the viewport without discarding the tile cache or geographic center. */
   public void resizeViewport(int width, int height) {
      int nextWidth = Math.max(1, width);
      int nextHeight = Math.max(1, height);
      if (nextWidth == this.width && nextHeight == this.height) return;
      int scale = guiScale();
      double centerX = this.camera.centerX(this.width * scale);
      double centerY = this.camera.centerY(this.height * scale);
      this.width = nextWidth;
      this.height = nextHeight;
      this.camera.recenterViewport(centerX, centerY, this.width * scale, this.height * scale);
      this.invalidateVisibleTileCache();
   }

   /** Center immediately; intended for HUDs whose player marker is fixed at the viewport center. */
   public void focusImmediate(double latitude, double longitude, int zoom) {
      int scale = guiScale();
      int clampedZoom = Mth.clamp(zoom, this.getMinZoom(), this.getMaxZoom());
      SlippyMapPoint point = CoordinateAdapters.toProviderPoint(latitude, longitude, this.getProvider());
      this.camera.focusImmediate(point.getX(clampedZoom), point.getY(clampedZoom), clampedZoom, this.width * scale, this.height * scale);
   }

   private void invalidateVisibleTileCache() {
      this.cachedVisibleMinX = Integer.MIN_VALUE;
      this.cachedVisibleMinY = Integer.MIN_VALUE;
      this.cachedVisibleMaxX = Integer.MIN_VALUE;
      this.cachedVisibleMaxY = Integer.MIN_VALUE;
      this.cachedVisibleZoom = Integer.MIN_VALUE;
      this.visibleTileCache.clear();
   }

   public void zoom(int step, int pivotX, int pivotY) {
      int scale = guiScale();
      this.camera.zoom(step, pivotX * scale, pivotY * scale, this.getMinZoom(), this.getMaxZoom());
   }

   public void drag(int deltaX, int deltaY) {
      int scale = guiScale();
      this.camera.pan(deltaX * scale, deltaY * scale);
   }

   public List<SlippyMapTilePos> getVisibleTiles() {
      int scale = guiScale();
      int cameraX = this.camera.getX();
      int cameraY = this.camera.getY();
      int cameraZoom = this.camera.getZoom();
      int minX = Mth.floor(cameraX / 256.0);
      int minY = Mth.floor(cameraY / 256.0);
      int maxX = Mth.ceil((cameraX + this.width * scale) / 256.0);
      int maxY = Mth.ceil((cameraY + this.height * scale) / 256.0);
      if (minX == this.cachedVisibleMinX && minY == this.cachedVisibleMinY
         && maxX == this.cachedVisibleMaxX && maxY == this.cachedVisibleMaxY
         && cameraZoom == this.cachedVisibleZoom) {
         return this.visibleTileCache;
      }
      this.cachedVisibleMinX = minX;
      this.cachedVisibleMinY = minY;
      this.cachedVisibleMaxX = maxX;
      this.cachedVisibleMaxY = maxY;
      this.cachedVisibleZoom = cameraZoom;
      this.visibleTileCache.clear();
      for (int tileY = minY; tileY < maxY; tileY++) {
         for (int tileX = minX; tileX < maxX; tileX++) {
            this.visibleTileCache.add(new SlippyMapTilePos(tileX, tileY, cameraZoom));
         }
      }
      this.cache.updateViewport(this.visibleTileCache);
      return this.visibleTileCache;
   }

   public List<SlippyMapTilePos> cascadeTiles(List<SlippyMapTilePos> tiles) {
      // Reuse the per-map scratch collections. Camera movement within the same tile no longer
      // allocates a fresh visible-position list/set every render frame.
      this.cascadeScratch.clear();
      for (SlippyMapTilePos pos : tiles) this.cascadeTile(this.cascadeScratch, pos);
      this.cascadeResult.clear();
      this.cascadeResult.addAll(this.cascadeScratch);
      this.cascadeResult.sort(TILE_ZOOM_ORDER);
      return this.cascadeResult;
   }

   private void cascadeTile(Set<SlippyMapTilePos> tiles, SlippyMapTilePos pos) {
      int size = 1 << pos.getZoom();
      if (pos.getY() >= 0 && pos.getY() < size) {
         SlippyMapTile image = this.getTile(pos);
         if (image != null && (image.isUploaded() || image.hasDecodedImage())) tiles.add(pos);

         if (pos.getZoom() > this.getMinZoom() && (image == null || !image.isUploaded() || image.getTransition() < 1.0F)) {
            this.cascadeTile(tiles, new SlippyMapTilePos(pos.getX() >> 1, pos.getY() >> 1, pos.getZoom() - 1));
         }
      }
   }

   public int getWidth() {
      return this.width;
   }

   public int getHeight() {
      return this.height;
   }

   public int getCameraX() {
      return this.camera.getX();
   }

   public int getCameraY() {
      return this.camera.getY();
   }

   public int getCameraZoom() {
      return this.camera.getZoom();
   }

   /** Current camera center in WGS84, including provider coordinate conversion. */
   public SlippyMapPoint getCenterWgs84() {
      int scale = guiScale();
      int centerX = this.camera.getX() + this.width * scale / 2;
      int centerY = this.camera.getY() + this.height * scale / 2;
      return this.toWgs84Point(new SlippyMapPoint(centerX, centerY, this.camera.getZoom()));
   }

   /** Return the horizontally wrapped copy of a world-pixel X closest to the camera center. */
   public int nearestWrappedPixelX(int pointX) {
      int worldPixels = TILE_SIZE * (1 << this.camera.getZoom());
      if (worldPixels <= 0) return pointX;
      int scale = guiScale();
      double center = this.camera.getX() + this.width * scale / 2.0;
      long copies = Math.round((center - pointX) / worldPixels);
      long wrapped = pointX + copies * (long)worldPixels;
      if (wrapped < Integer.MIN_VALUE) return Integer.MIN_VALUE;
      if (wrapped > Integer.MAX_VALUE) return Integer.MAX_VALUE;
      return (int)wrapped;
   }


   private void refreshCacheConfigurationIfNeeded() {
      if (this.cache.isCurrentConfiguration()) return;
      MapTileProvider provider = this.cache.getProvider();
      SlippyMapTileCache oldCache = this.cache;
      this.cache = new SlippyMapTileCache(provider);
      oldCache.shutdown();
      this.invalidateVisibleTileCache();
   }

   public void shutdown() {
      this.cache.shutdown();
   }

   public void reloadFailedTiles() {
      this.cache.reloadFailedTiles();
   }

   public int failedTileCount() {
      return this.cache.failedTileCount();
   }


   private static int guiScale() {
      Minecraft minecraft = Minecraft.getInstance();
      if (minecraft == null || minecraft.getWindow() == null) {
         return 1;
      }

      return Math.max(1, (int)Math.round(minecraft.getWindow().getGuiScale()));
   }

   private int getMinZoom() {
      return Math.max(MIN_ZOOM, this.getProvider().minZoom());
   }

   private int getMaxZoom() {
      return Math.min(MAX_ZOOM, this.getProvider().maxZoom());
   }

      private static class Camera {
      private double x;
      private double y;
      private double targetX;
      private double targetY;
      private double velocityX;
      private double velocityY;
      private int zoom;
      private boolean initialized;
      private long lastUpdateNanos;

      private Camera(SlippyMapPoint origin, int width, int height, int initialZoom) {
         this.zoom = initialZoom;
         this.x = origin.getX(initialZoom) - width / 2.0;
         this.y = origin.getY(initialZoom) - height / 2.0;
         this.targetX = this.x;
         this.targetY = this.y;
         this.initialized = true;
      }

      public void focus(int x, int y, int zoom, int width, int height, int screenOffsetX, int screenOffsetY, int minZoom, int maxZoom) {
         int clampedZoom = Mth.clamp(zoom, minZoom, maxZoom);
         double nextX = x - width / 2.0 - screenOffsetX;
         double nextY = y - height / 2.0 - screenOffsetY;
         if (clampedZoom != this.zoom && this.initialized && !reduceMotion()) {
            // Preserve the current geographic center when changing zoom, then chase the new target.
            // This avoids the old search behavior where a zoom change teleported the camera first.
            int difference = clampedZoom - this.zoom;
            double factor = Math.pow(2.0, difference);
            double currentCenterX = (this.x + width / 2.0) * factor;
            double currentCenterY = (this.y + height / 2.0) * factor;
            this.x = currentCenterX - width / 2.0;
            this.y = currentCenterY - height / 2.0;
            this.zoom = clampedZoom;
         } else if (clampedZoom != this.zoom) {
            this.zoom = clampedZoom;
         }
         this.targetX = nextX;
         this.targetY = nextY;
         this.velocityX = 0.0;
         this.velocityY = 0.0;
         if (!this.initialized || reduceMotion()) {
            this.x = nextX;
            this.y = nextY;
            this.initialized = true;
         }
      }


      public void focusImmediate(int x, int y, int zoom, int width, int height) {
         this.zoom = zoom;
         this.x = x - width / 2.0;
         this.y = y - height / 2.0;
         this.targetX = this.x;
         this.targetY = this.y;
         this.velocityX = 0.0;
         this.velocityY = 0.0;
         this.initialized = true;
      }

      public double centerX(int width) { return this.targetX + width / 2.0; }
      public double centerY(int height) { return this.targetY + height / 2.0; }

      public void recenterViewport(double centerX, double centerY, int width, int height) {
         this.x = centerX - width / 2.0;
         this.y = centerY - height / 2.0;
         this.targetX = this.x;
         this.targetY = this.y;
         this.velocityX = 0.0;
         this.velocityY = 0.0;
      }

      public void pan(int deltaX, int deltaY) {
         this.x += deltaX;
         this.y += deltaY;
         this.targetX += deltaX;
         this.targetY += deltaY;
         this.velocityX = deltaX;
         this.velocityY = deltaY;
      }

      public void zoom(int steps, int pivotX, int pivotY, int minZoom, int maxZoom) {
         if (steps == 0) return;
         int nextZoom = Mth.clamp(this.zoom + steps, minZoom, maxZoom);
         if (nextZoom == this.zoom) return;
         int difference = nextZoom - this.zoom;
         double factor = Math.pow(2.0, difference);
         this.x = (this.x + pivotX) * factor - pivotX;
         this.y = (this.y + pivotY) * factor - pivotY;
         this.targetX = (this.targetX + pivotX) * factor - pivotX;
         this.targetY = (this.targetY + pivotY) * factor - pivotY;
         this.zoom = nextZoom;
         this.velocityX = 0.0;
         this.velocityY = 0.0;
      }

      public void update(float partialTicks) {
         long now = System.nanoTime();
         double ticks = this.lastUpdateNanos == 0L ? 1.0 : (now - this.lastUpdateNanos) / 1_000_000_000.0 * 60.0;
         this.lastUpdateNanos = now;
         ticks = Math.max(0.05, Math.min(3.0, ticks));
         if (reduceMotion()) {
            this.x = this.targetX;
            this.y = this.targetY;
            this.velocityX = 0.0;
            this.velocityY = 0.0;
            return;
         }
         if (Math.abs(this.velocityX) > 0.05 || Math.abs(this.velocityY) > 0.05) {
            this.targetX += this.velocityX * 0.32 * ticks;
            this.targetY += this.velocityY * 0.32 * ticks;
            this.velocityX *= Math.pow(0.72, Math.max(0.25, ticks));
            this.velocityY *= Math.pow(0.72, Math.max(0.25, ticks));
         }
         double factor = 1.0 - Math.pow(0.68, Math.max(0.25, ticks));
         this.x += (this.targetX - this.x) * factor;
         this.y += (this.targetY - this.y) * factor;
         if (Math.abs(this.targetX - this.x) < 0.05) this.x = this.targetX;
         if (Math.abs(this.targetY - this.y) < 0.05) this.y = this.targetY;
      }

      private void wrapHorizontal(int worldPixels) {
         if (worldPixels <= 0 || !Double.isFinite(this.targetX) || !Double.isFinite(this.x)) return;
         double shift = Math.floor(this.targetX / worldPixels) * worldPixels;
         if (shift == 0.0) return;
         this.x -= shift;
         this.targetX -= shift;
      }

      private void clampVertical(int worldPixels, int viewportHeight) {
         if (worldPixels <= 0 || viewportHeight <= 0 || !Double.isFinite(this.targetY) || !Double.isFinite(this.y)) return;
         if (viewportHeight >= worldPixels) {
            double centered = (worldPixels - viewportHeight) / 2.0;
            this.y = centered;
            this.targetY = centered;
            this.velocityY = 0.0;
            return;
         }

         double maxY = worldPixels - viewportHeight;
         double clampedTarget = Math.max(0.0, Math.min(maxY, this.targetY));
         double clampedY = Math.max(0.0, Math.min(maxY, this.y));
         if (clampedTarget != this.targetY || clampedY != this.y) this.velocityY = 0.0;
         this.targetY = clampedTarget;
         this.y = clampedY;
      }

      public int getX() {
         return Mth.floor(this.x);
      }

      public int getY() {
         return Mth.floor(this.y);
      }

      public int getZoom() {
         return this.zoom;
      }

      private static boolean reduceMotion() {
         return ClientMapAnimationState.reducedMotion();
      }
   }

}
