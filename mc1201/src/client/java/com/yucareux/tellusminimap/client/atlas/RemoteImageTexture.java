package com.yucareux.tellusminimap.client.atlas;

import com.mojang.blaze3d.platform.NativeImage;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.runtime.ClientResourceBudget;
import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import com.yucareux.tellusminimap.runtime.HttpSecurityPolicy;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/**
 * Bounded asynchronous downloader for encyclopedia/media thumbnails.
 *
 * <p>A texture may have several transport URLs for the same image. The downloader tries them in
 * order, so a blocked overseas image host can transparently fall back to an Atlas media proxy.
 * Only one image is decoded and only one GPU texture is created.</p>
 */
public final class RemoteImageTexture implements AutoCloseable {
   private static final AtomicLong NEXT_ID = new AtomicLong();
   private static final int MAX_BYTES = 6 * 1024 * 1024;
   private static final int IMAGE_CONNECT_TIMEOUT_MS = 4500;
   private static final int IMAGE_READ_TIMEOUT_MS = 10000;
   private static final int MAX_TRANSPORT_ATTEMPTS = 2;
   private static final int MAX_SOURCE_DIMENSION = 8192;
   private static final long MAX_RAW_PIXELS = ClientResourceBudget.current().maxDecodedImagePixels();
   private static final int DEFAULT_TARGET_DIMENSION = ClientResourceBudget.current().imageTargetDimension();
   private static final long BYTE_CACHE_BUDGET = ClientResourceBudget.current().mediaByteCacheBytes();
   private static final Object BYTE_CACHE_LOCK = new Object();
   private static final LinkedHashMap<String, byte[]> BYTE_CACHE = new LinkedHashMap<>(16, 0.75F, true);
   private static long byteCacheSize;

   private final Object lock = new Object();
   private final List<String> urls;
   private final int targetDimension;
   private volatile boolean closed;
   private volatile boolean failed;
   private volatile int pixelWidth;
   private volatile int pixelHeight;
   private volatile String resolvedUrl = "";
   private NativeImage image;
   private DynamicTexture texture;
   private ResourceLocation location;
   private final DataHttpTransport.RequestGroup requests = new DataHttpTransport.RequestGroup();
   private Future<?> task;
   private final long queuedAtNanos = System.nanoTime();

   public RemoteImageTexture(String url) {
      this(MediaUrlResolver.candidates(url), DEFAULT_TARGET_DIMENSION);
   }

   public RemoteImageTexture(Collection<String> urls) {
      this(urls, DEFAULT_TARGET_DIMENSION);
   }

   public RemoteImageTexture(Collection<String> urls, int targetDimension) {
      LinkedHashSet<String> cleaned = new LinkedHashSet<>();
      if (urls != null) {
         for (String url : urls) {
            String value = Objects.requireNonNullElse(url, "").trim();
            if (value.isBlank()) continue;
            // Re-resolve at texture creation time so a host failure learned from the previous
            // carousel image can make the regional proxy the first candidate for the next image.
            cleaned.addAll(MediaUrlResolver.candidates(value));
         }
      }
      this.urls = List.copyOf(cleaned);
      this.targetDimension = Math.max(128, Math.min(1280, targetDimension));
      if (!this.urls.isEmpty()) {
         try {
            this.task = DataAsyncScheduler.submitBackground(this::download);
         } catch (RejectedExecutionException busy) {
            this.failed = true;
            TellusMinimap.LOGGER.debug("Atlas image queue is full; dropping thumbnail request");
         }
      }
   }

   public boolean failed() { return this.failed; }
   public boolean available() { return !this.urls.isEmpty() && !this.failed; }
   public boolean ready() { synchronized (this.lock) { return this.image != null || this.location != null; } }
   public int width() { return this.pixelWidth; }
   public int height() { return this.pixelHeight; }
   public String resolvedUrl() { return this.resolvedUrl; }

   /** Must be called from the render thread. */
   public ResourceLocation location() {
      synchronized (this.lock) {
         if (this.closed) return null;
         if (this.location == null && this.image != null) {
            NativeImage pending = this.image;
            this.image = null;
            DynamicTexture created = null;
            try {
               created = new DynamicTexture(pending);
               created.upload();
               ResourceLocation id = TellusMinimap.id("atlas_image_" + NEXT_ID.incrementAndGet());
               Minecraft.getInstance().getTextureManager().register(id, created);
               this.texture = created;
               this.location = id;
            } catch (RuntimeException | Error failure) {
               if (created != null) created.close(); else pending.close();
               TellusMinimap.LOGGER.warn("Failed encyclopedia texture upload", failure);
               this.failed = true;
            }
         }
         return this.location;
      }
   }

   private void download() {
      long startedAt = System.nanoTime();
      long generation = this.requests.generation();
      Exception lastFailure = null;
      for (String candidate : this.urls) {
         if (this.closed || Thread.currentThread().isInterrupted()) return;
         NativeImage decoded = null;
         try {
            long candidateStartedAt = System.nanoTime();
            byte[] encoded = cachedBytes(candidate);
            boolean cacheHit = encoded != null;
            if (encoded == null) encoded = this.downloadBytes(candidate, generation);
            long downloadedAt = System.nanoTime();
            if (this.closed || Thread.currentThread().isInterrupted()) return;
            decoded = decodeImage(encoded);
            int width = decoded.getWidth();
            int height = decoded.getHeight();
            long pixels = (long)width * height;
            if (width <= 0 || height <= 0 || width > MAX_SOURCE_DIMENSION || height > MAX_SOURCE_DIMENSION || pixels > MAX_RAW_PIXELS) {
               throw new IOException("unexpected encyclopedia image dimensions");
            }
            if (Math.max(width, height) > this.targetDimension) {
               double scale = this.targetDimension / (double)Math.max(width, height);
               int targetWidth = Math.max(1, (int)Math.round(width * scale));
               int targetHeight = Math.max(1, (int)Math.round(height * scale));
               NativeImage resized = new NativeImage(targetWidth, targetHeight, false);
               decoded.resizeSubRectTo(0, 0, width, height, resized);
               decoded.close();
               decoded = resized;
               width = targetWidth;
               height = targetHeight;
            }
            cacheBytes(candidate, encoded);
            this.pixelWidth = width;
            this.pixelHeight = height;
            this.resolvedUrl = candidate;
            MediaUrlResolver.noteDirectSuccess(candidate);
            synchronized (this.lock) {
               if (this.closed) decoded.close();
               else {
                  this.image = decoded;
                  decoded = null;
               }
            }
            long finishedAt = System.nanoTime();
            if ((finishedAt - this.queuedAtNanos) / 1_000_000L >= 2000L) {
               TellusMinimap.LOGGER.info(
                  "Atlas slow image: host={} cache={} queueMs={} fetchMs={} decodeMs={} totalMs={} bytes={}",
                  URI.create(candidate).getHost(), cacheHit,
                  (startedAt - this.queuedAtNanos) / 1_000_000L,
                  (downloadedAt - candidateStartedAt) / 1_000_000L,
                  (finishedAt - downloadedAt) / 1_000_000L,
                  (finishedAt - this.queuedAtNanos) / 1_000_000L, encoded.length);
            }
            return;
         } catch (Exception error) {
            lastFailure = error;
            MediaUrlResolver.noteDirectFailure(candidate);
            if (decoded != null) decoded.close();
            TellusMinimap.LOGGER.debug("Atlas image transport failed; trying fallback: {}", error.getMessage());
         }
      }
      if (!this.closed) {
         this.failed = true;
          TellusMinimap.LOGGER.warn("Failed encyclopedia image after {} transport candidate(s): {}",
             this.urls.size(), lastFailure == null ? "unknown" : lastFailure.getMessage());
      }
   }

   private static NativeImage decodeImage(byte[] encoded) throws IOException {
      try {
         return NativeImage.read(encoded);
      } catch (IOException nativeFailure) {
         BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(encoded));
         if (decoded == null) throw nativeFailure;
         NativeImage image = new NativeImage(decoded.getWidth(), decoded.getHeight(), false);
         try {
            for (int y = 0; y < decoded.getHeight(); y++) for (int x = 0; x < decoded.getWidth(); x++) {
               int argb = decoded.getRGB(x, y);
               image.setPixelRGBA(x, y, argbToAbgr(argb));
            }
            return image;
         } catch (RuntimeException | Error failure) {
            image.close();
            throw failure;
         }
      }
   }

   private static int argbToAbgr(int argb) {
      return (argb & 0xFF000000) | ((argb & 0x00FF0000) >>> 16)
         | (argb & 0x0000FF00) | ((argb & 0x000000FF) << 16);
   }

   private byte[] downloadBytes(String url, long generation) throws IOException {
      URI uri = URI.create(url);
      // Atlas gateways are explicitly configured by the player and may intentionally live on
      // localhost/LAN. Provider-supplied media URLs are untrusted and must resolve exclusively
      // to public addresses so encyclopedia metadata cannot turn the client into a LAN probe.
      if (!AtlasGatewayAuth.isConfiguredAtlasOrigin(uri)) HttpSecurityPolicy.requirePublicDestination(uri);
      IOException lastFailure = null;
      // Try an alternate route before repeating a failed route. Keep retries for single-URL images.
      int attempts = this.urls.size() > 1 ? 1 : MAX_TRANSPORT_ATTEMPTS;
      for (int attempt = 1; attempt <= attempts; attempt++) {
         try {
            DataHttpTransport.Response response = DataHttpTransport.get(
               uri, this.requests, generation, IMAGE_CONNECT_TIMEOUT_MS, IMAGE_READ_TIMEOUT_MS, MAX_BYTES,
               "TellusMinimap/0.0.1 (Minecraft Mod; geographic media)",
               AtlasGatewayAuth.headers(uri, Map.of("Accept", "image/png,image/jpeg,image/*;q=0.5"))
            );
            if (response.status() != 200) throw new IOException("HTTP " + response.status());
            String type = response.header("Content-Type").toLowerCase();
            if (!type.isBlank() && !type.startsWith("image/")) throw new IOException("unexpected image content type");
            byte[] bytes = response.body();
            if (bytes.length == 0) throw new IOException("empty image response");
            return bytes;
         } catch (IOException failure) {
            lastFailure = failure;
            if (attempt < attempts) {
               try {
                  Thread.sleep(180L * attempt);
               } catch (InterruptedException interrupted) {
                  Thread.currentThread().interrupt();
                  throw new IOException("image retry interrupted", interrupted);
               }
            }
         }
      }
      throw lastFailure == null ? new IOException("image request failed") : lastFailure;
   }

   private static byte[] cachedBytes(String key) {
      synchronized (BYTE_CACHE_LOCK) {
         return BYTE_CACHE.get(key);
      }
   }

   private static void cacheBytes(String key, byte[] value) {
      if (value.length > BYTE_CACHE_BUDGET / 2) return;
      synchronized (BYTE_CACHE_LOCK) {
         byte[] previous = BYTE_CACHE.put(key, value);
         if (previous != null) byteCacheSize -= previous.length;
         byteCacheSize += value.length;
         var iterator = BYTE_CACHE.entrySet().iterator();
         while (byteCacheSize > BYTE_CACHE_BUDGET && iterator.hasNext()) {
            Map.Entry<String, byte[]> oldest = iterator.next();
            byteCacheSize -= oldest.getValue().length;
            iterator.remove();
         }
      }
   }

   public static void clearSharedCache() {
      synchronized (BYTE_CACHE_LOCK) {
         BYTE_CACHE.clear();
         byteCacheSize = 0L;
      }
   }

   @Override
   public void close() {
      Future<?> currentTask = this.task;
      if (currentTask != null) currentTask.cancel(true);
      this.requests.cancel();
      ResourceLocation releaseLocation;
      DynamicTexture releaseTexture;
      NativeImage releaseImage;
      synchronized (this.lock) {
         if (this.closed) return;
         this.closed = true;
         releaseLocation = this.location;
         releaseTexture = this.texture;
         releaseImage = this.image;
         this.location = null;
         this.texture = null;
         this.image = null;
      }
      if (releaseLocation != null) Minecraft.getInstance().getTextureManager().release(releaseLocation);
      else if (releaseTexture != null) releaseTexture.close();
      if (releaseImage != null) releaseImage.close();
   }
}
