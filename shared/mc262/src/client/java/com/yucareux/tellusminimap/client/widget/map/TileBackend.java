package com.yucareux.tellusminimap.client.widget.map;

import com.mojang.blaze3d.platform.NativeImage;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.diagnostics.DataSourceKind;
import com.yucareux.tellusminimap.diagnostics.DataSourceOutcome;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Process-wide runtime for one map-provider request identity. The public cache object is only a
 * lease; this backend owns the load lifecycle and coordinates the extracted HTTP, disk, failure,
 * scheduler and texture components without changing their individual policies.
 */
final class TileBackend {
   record Key(String providerId, String requestFingerprint) {}

   private final Key key;
   private final MapTileProvider provider;
   private final String apiKey;
   private final LocalDate observationDate;
   private final Path cacheRoot;
   private final Path cacheNamespaceRoot;
   private final ScheduledThreadPoolExecutor reaper;
   private final Consumer<TileBackend> idleExpiry;
   private final TileTextureStore textureStore;
   private final TileFailurePolicy failurePolicy = new TileFailurePolicy();
   private final TileHttpClient httpClient;
   private final TileLoadScheduler loadScheduler;
   private final ConcurrentHashMap<Long, List<SlippyMapTilePos>> viewportLeases = new ConcurrentHashMap<>();
   private final AtomicInteger references = new AtomicInteger();
   private final AtomicLong generation = new AtomicLong();
   private final AtomicLong downloadedBytes = new AtomicLong();
   private volatile ScheduledFuture<?> cleanupTask;
   private volatile boolean networkSuspended = true;
   private volatile boolean closed;

   TileBackend(
      Key key,
      MapTileProvider provider,
      String apiKey,
      LocalDate observationDate,
      Path cacheRoot,
      ScheduledThreadPoolExecutor reaper,
      Consumer<TileBackend> idleExpiry
   ) {
      this.key = key;
      this.provider = provider;
      this.apiKey = apiKey;
      this.observationDate = observationDate;
      this.cacheRoot = cacheRoot;
      this.reaper = reaper;
      this.idleExpiry = idleExpiry;
      this.cacheNamespaceRoot = this.cacheRoot.resolve(this.provider.id()).resolve("v2-" + shortFingerprint(this.key.requestFingerprint()));
      this.httpClient = new TileHttpClient(this.provider.id(), bytes -> this.downloadedBytes.addAndGet(bytes));
      this.loadScheduler = new TileLoadScheduler(this.provider.minZoom());
      TileDiskCache.schedulePrune(this.cacheRoot, this.reaper);
      this.textureStore = new TileTextureStore(pos -> {
         this.loadScheduler.cancel(pos);
         this.failurePolicy.clearTile(pos);
      });
   }

   static Key keyFor(MapTileProvider provider, String apiKey, LocalDate observationDate) {
      StringBuilder identity = new StringBuilder(256)
         .append("cache-v2\n")
         .append(provider.urlTemplate()).append('\n')
         .append(provider.overlayUrlTemplate()).append('\n')
         .append(provider.coordinateSystem()).append('\n')
         .append(Objects.requireNonNullElse(apiKey, ""));
      if (provider.timeAware()) identity.append('\n').append(Objects.requireNonNull(observationDate, "observationDate"));
      return new Key(provider.id(), sha256(identity.toString()));
   }

   Key key() { return this.key; }
   MapTileProvider provider() { return this.provider; }
   int failedTileCount() { return this.failurePolicy.failedCount(); }
   boolean closed() { return this.closed; }
   int referenceCount() { return this.references.get(); }

   void acquire() {
      this.references.incrementAndGet();
      this.networkSuspended = false;
      ScheduledFuture<?> cleanup = this.cleanupTask;
      if (cleanup != null) cleanup.cancel(false);
      this.cleanupTask = null;
   }

   void release() {
      if (this.references.updateAndGet(value -> Math.max(0, value - 1)) != 0) return;
      this.suspendNetwork();
      int idleSeconds = intProperty("tellusminimap.map.cacheIdleSeconds", 30, 5, 1800);
      this.cleanupTask = this.reaper.schedule(() -> this.idleExpiry.accept(this), idleSeconds, TimeUnit.SECONDS);
   }

   void suspendNetwork() {
      this.networkSuspended = true;
      this.generation.incrementAndGet();
      this.loadScheduler.cancelAll();
      this.httpClient.cancelAll();
   }

   void cancelActiveLoadsForDiskClear() {
      this.generation.incrementAndGet();
      this.loadScheduler.cancelAll();
      this.httpClient.cancelAll();
   }

   synchronized void updateViewport(long viewportId, List<SlippyMapTilePos> visibleTiles) {
      if (this.closed) return;
      if (visibleTiles == null || visibleTiles.isEmpty()) {
         this.viewportLeases.remove(viewportId);
      } else {
         this.viewportLeases.put(viewportId, List.copyOf(visibleTiles));
      }
      this.refreshScheduledViewports();
   }

   synchronized void releaseViewport(long viewportId) {
      if (this.viewportLeases.remove(viewportId) != null && !this.closed) this.refreshScheduledViewports();
   }

   private void refreshScheduledViewports() {
      this.loadScheduler.updateViewports(List.copyOf(this.viewportLeases.values()), this.httpClient::cancel);
   }

   SlippyMapTile getTile(SlippyMapTilePos pos) {
      TileTextureStore.Access access = this.textureStore.getOrCreate(pos, tile -> {
         if (this.failurePolicy.retryAllowed(pos)) this.startLoading(pos, tile);
      });
      SlippyMapTile tile = access.tile();
      if (access.isHit()) {
         boolean needsInitialLoad = !tile.hasDecodedImage() && !tile.isUploaded();
         boolean needsStaleRefresh = this.failurePolicy.isStale(pos) && !tile.hasDecodedImage();
         if ((needsInitialLoad || needsStaleRefresh) && this.failurePolicy.retryAllowed(pos)) this.startLoading(pos, tile);
      }
      return tile;
   }

   private void startLoading(SlippyMapTilePos pos, SlippyMapTile tile) {
      if (this.closed || this.networkSuspended || this.references.get() <= 0) return;
      long requestGeneration = this.generation.get();
      this.loadScheduler.submit(pos, () -> {
         NativeImage image = this.downloadImage(pos, requestGeneration);
         if (image != null) {
            if (this.isCurrent(requestGeneration) && this.loadScheduler.isVisible(pos)) tile.supplyImage(image); else image.close();
         }
         return null;
      });
   }

   private boolean isCurrent(long requestGeneration) {
      return !this.closed && !this.networkSuspended && this.references.get() > 0
         && this.generation.get() == requestGeneration && !Thread.currentThread().isInterrupted();
   }

   void clearMemoryCache() {
      this.generation.incrementAndGet();
      this.loadScheduler.cancelAll();
      this.httpClient.cancelAll();
      this.textureStore.clear();
      this.failurePolicy.resetAll();
   }

   void reloadFailedTiles() {
      List<SlippyMapTilePos> failed = this.failurePolicy.failedTilesSnapshot();
      for (SlippyMapTilePos pos : failed) {
         try {
            TileDiskCache.deleteEntry(this.cachePath(pos));
         } catch (IOException error) {
            TellusMinimap.LOGGER.debug("Failed to delete cached map tile {}", pos, error);
         }
      }
      this.failurePolicy.clearFailedTiles(failed);
      this.failurePolicy.resetCircuit();
      this.textureStore.invalidateAll(failed);
   }

   SlippyMapTileCache.CacheStats stats() {
      long ready = this.textureStore.readyCount();
      long pendingImages = this.textureStore.pendingDecodedCount();
      return new SlippyMapTileCache.CacheStats(
         this.provider.id(), this.references.get(), this.textureStore.size(), this.loadScheduler.loadingCount(),
         this.failurePolicy.failedCount(), this.textureStore.cacheHits(), this.textureStore.cacheMisses(), this.downloadedBytes.get(),
         pendingImages * TileTextureStore.ESTIMATED_TILE_BYTES, ready * TileTextureStore.ESTIMATED_TILE_BYTES, this.textureStore.tileBudget()
      );
   }

   private NativeImage downloadImage(SlippyMapTilePos pos, long requestGeneration) {
      DataSourceDiagnostics.Span span = DataSourceDiagnostics.get().start(
         DataSourceKind.MAP_TILES, "load_tile", this.provider.id() + ":" + pos
      );
      NativeImage image = null;
      NativeImage staleImage = null;
      long diskEpoch = TileDiskCache.epoch();
      try {
         if (!this.isCurrent(requestGeneration)) {
            span.finish(DataSourceOutcome.CANCELLED, null, "map no longer visible");
            return null;
         }
         Path cachePath = this.cachePath(pos);
         if (Files.isRegularFile(cachePath)) {
            if (TileDiskCache.isFresh(cachePath)) {
               try (InputStream input = new BufferedInputStream(Files.newInputStream(cachePath))) {
                  image = validateTileImage(decodeTileImage(input));
                  try { Files.setLastModifiedTime(cachePath, FileTime.fromMillis(System.currentTimeMillis())); } catch (IOException ignored) {}
                  this.failurePolicy.clearTile(pos);
                  span.cache("disk").success("cache hit");
                  NativeImage result = image;
                  image = null;
                  return result;
               } catch (IOException | RuntimeException corrupt) {
                  try {
                     TileDiskCache.deleteEntry(cachePath);
                  } catch (IOException deleteFailure) {
                     TellusMinimap.LOGGER.debug("Failed to delete corrupt cached map tile {}", cachePath, deleteFailure);
                  }
               }
            } else {
               try (InputStream input = new BufferedInputStream(Files.newInputStream(cachePath))) {
                  staleImage = validateTileImage(decodeTileImage(input));
               } catch (IOException | RuntimeException corrupt) {
                  if (staleImage != null) { staleImage.close(); staleImage = null; }
                  try {
                     TileDiskCache.deleteEntry(cachePath);
                  } catch (IOException ignored) {}
               }
            }
         }

         if (this.failurePolicy.circuitOpen()) {
            this.failurePolicy.deferForOpenCircuit(pos);
            if (staleImage != null) return this.useStale(pos, staleImage, span, null, "provider circuit open");
            span.finish(DataSourceOutcome.UNAVAILABLE, null, "map provider circuit breaker is open");
            return null;
         }
         image = this.httpClient.readImage(
            pos, this.provider.tileUri(pos, this.apiKey, this.observationDate), span,
            () -> this.isCurrent(requestGeneration), TileBackend::decodeTileImage
         );
         this.failurePolicy.noteNetworkSuccess();
         URI overlayUri = this.provider.overlayTileUri(pos, this.apiKey, this.observationDate);
         if (overlayUri != null && this.isCurrent(requestGeneration)) {
            try (NativeImage overlay = this.httpClient.readImage(
               pos, overlayUri, span, () -> this.isCurrent(requestGeneration), TileBackend::decodeTileImage
            )) {
               this.applyOverlay(image, overlay);
            } catch (IOException overlayFailure) {
               TellusMinimap.LOGGER.debug("Failed optional map overlay {}", pos, overlayFailure);
            }
         }
         if (!this.isCurrent(requestGeneration)) throw new CancelledLoadException();
         TileDiskCache.write(cachePath, image, diskEpoch);
         if (staleImage != null) { staleImage.close(); staleImage = null; }
         this.failurePolicy.clearTile(pos);
         span.cache("network").success("downloaded");
         NativeImage result = image;
         image = null;
         return result;
      } catch (CancelledLoadException cancelled) {
         if (image != null) image.close();
         if (staleImage != null) staleImage.close();
         span.finish(DataSourceOutcome.CANCELLED, cancelled, "map no longer visible");
         return null;
      } catch (IOException | RuntimeException failure) {
         if (image != null) image.close();
         if (!this.isCurrent(requestGeneration)) {
            if (staleImage != null) staleImage.close();
            span.finish(DataSourceOutcome.CANCELLED, failure, "map no longer visible");
            return null;
         }
         int circuitSeconds = this.failurePolicy.noteLoadFailure(pos, failure);
         if (circuitSeconds > 0) {
            TellusMinimap.LOGGER.info(
               "Temporarily pausing {} map downloads for {} seconds after repeated network failures.",
               this.provider.id(), circuitSeconds
            );
         }
         if (staleImage != null) return this.useStale(pos, staleImage, span, failure, "stale-if-error");
         span.finish(TileFailurePolicy.classifyOutcome(failure), failure, failure.getMessage());
         TellusMinimap.LOGGER.warn("Failed map tile {} from {}: {}", pos, this.provider.id(), failure.getMessage());
         return null;
      }
   }

   private NativeImage useStale(
      SlippyMapTilePos pos, NativeImage staleImage, DataSourceDiagnostics.Span span, Throwable failure, String message
   ) {
      this.failurePolicy.noteStaleServed(pos);
      span.cache("stale").finish(
         failure == null ? DataSourceOutcome.UNAVAILABLE : TileFailurePolicy.classifyOutcome(failure), failure, message
      );
      return staleImage;
   }

   private static NativeImage decodeTileImage(InputStream input) throws IOException {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream(16 * 1024);
      input.transferTo(bytes);
      byte[] encoded = bytes.toByteArray();
      try {
         return NativeImage.read(encoded);
      } catch (IOException nativeFailure) {
         BufferedImage decoded = ImageIO.read(new java.io.ByteArrayInputStream(encoded));
         if (decoded == null) throw nativeFailure;
         NativeImage image = new NativeImage(decoded.getWidth(), decoded.getHeight(), false);
         for (int y = 0; y < decoded.getHeight(); y++) for (int x = 0; x < decoded.getWidth(); x++) {
            int argb = decoded.getRGB(x, y);
            image.setPixelABGR(x, y, (argb & 0xFF000000) | ((argb & 0x00FF0000) >>> 16) | (argb & 0x0000FF00) | ((argb & 0x000000FF) << 16));
         }
         return image;
      }
   }

   private static NativeImage validateTileImage(NativeImage image) throws IOException {
      int width = image.getWidth();
      int height = image.getHeight();
      long pixels = (long)width * height;
      if (width <= 0 || height <= 0 || width > TileTextureStore.MAX_TILE_DIMENSION || height > TileTextureStore.MAX_TILE_DIMENSION || pixels > (long)TileTextureStore.MAX_TILE_DIMENSION * TileTextureStore.MAX_TILE_DIMENSION) {
         image.close();
         throw new IOException("Unexpected map tile dimensions: " + width + "x" + height);
      }
      return image;
   }

   private Path cachePath(SlippyMapTilePos pos) {
      return this.cacheNamespaceRoot.resolve(pos.getCacheName());
   }

   private void applyOverlay(NativeImage base, NativeImage overlay) {
      int width = Math.min(base.getWidth(), overlay.getWidth());
      int height = Math.min(base.getHeight(), overlay.getHeight());
      for (int y = 0; y < height; y++) {
         for (int x = 0; x < width; x++) {
            int color = net.minecraft.util.ARGB.toABGR(overlay.getPixel(x, y));
            int alpha = color >>> 24 & 255;
            int red = color & 255;
            int green = color >>> 8 & 255;
            int blue = color >>> 16 & 255;
            if (alpha > 8 && (red > 28 || green > 28 || blue > 28)) {
               base.setPixelABGR(x, y, blendAbgr(net.minecraft.util.ARGB.toABGR(base.getPixel(x, y)), color));
            }
         }
      }
   }

   /** Straight-alpha compositing for NativeImage's ABGR packed pixel format. */
   static int blendAbgr(int base, int overlay) {
      int overlayAlpha = overlay >>> 24 & 255;
      if (overlayAlpha <= 0) return base;
      if (overlayAlpha >= 255) return overlay;

      int baseAlpha = base >>> 24 & 255;
      int inverse = 255 - overlayAlpha;
      int outAlpha = overlayAlpha + (baseAlpha * inverse + 127) / 255;
      if (outAlpha <= 0) return 0;

      int red = blendChannel(base & 255, baseAlpha, overlay & 255, overlayAlpha, inverse, outAlpha);
      int green = blendChannel(base >>> 8 & 255, baseAlpha, overlay >>> 8 & 255, overlayAlpha, inverse, outAlpha);
      int blue = blendChannel(base >>> 16 & 255, baseAlpha, overlay >>> 16 & 255, overlayAlpha, inverse, outAlpha);
      return red | green << 8 | blue << 16 | outAlpha << 24;
   }

   private static int blendChannel(int base, int baseAlpha, int overlay, int overlayAlpha, int inverse, int outAlpha) {
      int premultiplied = overlay * overlayAlpha + (base * baseAlpha * inverse + 127) / 255;
      return Math.max(0, Math.min(255, (premultiplied + outAlpha / 2) / outAlpha));
   }

   synchronized void close() {
      if (this.closed) return;
      this.closed = true;
      this.viewportLeases.clear();
      this.suspendNetwork();
      this.textureStore.clear();
      this.failurePolicy.clearTileStates();
   }

   private static String sha256(String value) {
      try {
         byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
         return HexFormat.of().formatHex(digest);
      } catch (NoSuchAlgorithmException impossible) {
         throw new IllegalStateException("SHA-256 is unavailable", impossible);
      }
   }

   private static String shortFingerprint(String fingerprint) {
      return fingerprint == null || fingerprint.isBlank() ? "default" : fingerprint.substring(0, Math.min(20, fingerprint.length()));
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }

   private static final class CancelledLoadException extends IOException {
      private CancelledLoadException() { super("Map tile load cancelled"); }
   }
}
