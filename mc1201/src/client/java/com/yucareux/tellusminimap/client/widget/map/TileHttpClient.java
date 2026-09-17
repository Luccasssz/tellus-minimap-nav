package com.yucareux.tellusminimap.client.widget.map;

import com.mojang.blaze3d.platform.NativeImage;
import com.yucareux.tellusminimap.client.atlas.AtlasGatewayAuth;
import com.yucareux.tellusminimap.diagnostics.DataSourceDiagnostics;
import com.yucareux.tellusminimap.runtime.HttpSecurityPolicy;
import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * Owns map-tile HTTP connections and their cancellation lifecycle.
 *
 * <p>Connection lifecycle, streaming decode and per-tile cancellation remain tile-specific, while
 * redirect/destination safety is delegated to the shared {@link HttpSecurityPolicy}.</p>
 */
final class TileHttpClient {
   private final String providerId;
   private final LongConsumer downloadedBytes;
   private final Set<HttpURLConnection> activeConnections = ConcurrentHashMap.newKeySet();
   private final ConcurrentHashMap<SlippyMapTilePos, HttpURLConnection> activeConnectionsByTile = new ConcurrentHashMap<>();

   TileHttpClient(String providerId, LongConsumer downloadedBytes) {
      this.providerId = providerId;
      this.downloadedBytes = downloadedBytes;
   }

   NativeImage readImage(
      SlippyMapTilePos pos,
      URI uri,
      DataSourceDiagnostics.Span span,
      BooleanSupplier requestActive,
      ImageDecoder decoder
   ) throws IOException {
      if (!requestActive.getAsBoolean()) throw new CancelledRequestException();
      Map<String, String> initialHeaders = AtlasGatewayAuth.headers(uri, Map.of());
      HttpSecurityPolicy.RedirectState security = HttpSecurityPolicy.start(uri, initialHeaders);

      for (;;) {
         if (!requestActive.getAsBoolean()) throw new CancelledRequestException();
         URI current = security.uri();
         HttpURLConnection connection = (HttpURLConnection)current.toURL().openConnection();
         this.activeConnections.add(connection);
         this.activeConnectionsByTile.put(pos, connection);
         try {
            connection.setConnectTimeout(intProperty("tellusminimap.map.connectTimeoutMs", 3000, 500, 30000));
            connection.setReadTimeout(intProperty("tellusminimap.map.readTimeoutMs", 5000, 500, 60000));
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "TellusMinimap/0.0.1 (Minecraft Mod)");
            security.headers().forEach(connection::setRequestProperty);
            int status = connection.getResponseCode();
            if (!requestActive.getAsBoolean()) throw new CancelledRequestException();
            if (HttpSecurityPolicy.isRedirect(status)) {
               security = security.follow(connection.getHeaderField("Location"));
               continue;
            }

            span.httpStatus(status);
            if (status != 200) throw new HttpStatusException(status, "HTTP " + status + " from " + this.providerId);
            int maxResponseBytes = intProperty("tellusminimap.map.maxTileResponseBytes", 8 * 1024 * 1024, 256 * 1024, 64 * 1024 * 1024);
            long contentLength = connection.getContentLengthLong();
            if (contentLength > maxResponseBytes) {
               throw new IOException("Map tile response is too large: " + contentLength + " bytes");
            }
            try (CountingInputStream counted = new CountingInputStream(new BufferedInputStream(connection.getInputStream()), maxResponseBytes)) {
               NativeImage result = decoder.decode(counted);
               long bytes = counted.count();
               this.downloadedBytes.accept(bytes);
               span.bytes(bytes);
               return result;
            }
         } finally {
            this.activeConnections.remove(connection);
            this.activeConnectionsByTile.remove(pos, connection);
            connection.disconnect();
         }
      }
   }

   void cancel(SlippyMapTilePos pos) {
      HttpURLConnection connection = this.activeConnectionsByTile.remove(pos);
      if (connection != null) connection.disconnect();
   }

   void cancelAll() {
      for (HttpURLConnection connection : this.activeConnections) connection.disconnect();
      this.activeConnections.clear();
      this.activeConnectionsByTile.clear();
   }

   @FunctionalInterface
   interface ImageDecoder {
      NativeImage decode(InputStream input) throws IOException;
   }

   static final class HttpStatusException extends IOException {
      private final int status;

      HttpStatusException(int status, String message) {
         super(message);
         this.status = status;
      }

      int status() {
         return this.status;
      }
   }

   private static final class CancelledRequestException extends IOException {
      private CancelledRequestException() {
         super("Map tile load cancelled");
      }
   }

   private static final class CountingInputStream extends FilterInputStream {
      private long count;
      private final long maxBytes;

      private CountingInputStream(InputStream in, long maxBytes) {
         super(in);
         this.maxBytes = maxBytes;
      }

      @Override
      public int read() throws IOException {
         int value = super.read();
         if (value >= 0) this.addCount(1);
         return value;
      }

      @Override
      public int read(byte[] bytes, int offset, int length) throws IOException {
         int read = super.read(bytes, offset, length);
         if (read > 0) this.addCount(read);
         return read;
      }

      private void addCount(long amount) throws IOException {
         this.count += amount;
         if (this.count > this.maxBytes) throw new IOException("Map tile response exceeded " + this.maxBytes + " bytes");
      }

      private long count() {
         return this.count;
      }
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }
}
