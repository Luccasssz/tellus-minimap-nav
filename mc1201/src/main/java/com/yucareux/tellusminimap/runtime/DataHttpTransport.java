package com.yucareux.tellusminimap.runtime;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Loader-neutral bounded HTTP transport shared by non-tile data providers. */
public final class DataHttpTransport {
   private DataHttpTransport() {}

   public static Response get(
      URI uri,
      RequestGroup group,
      long generation,
      int connectTimeoutMs,
      int readTimeoutMs,
      int maxResponseBytes,
      String userAgent,
      Map<String, String> headers
   ) throws IOException {
      Objects.requireNonNull(uri, "uri");
      Objects.requireNonNull(group, "group");
      HttpSecurityPolicy.RedirectState security = HttpSecurityPolicy.start(uri, headers);

      for (;;) {
         URI current = security.uri();
         if (!group.isCurrent(generation)) throw new RequestCancelledException();
         URLConnection raw = current.toURL().openConnection();
         if (!(raw instanceof HttpURLConnection connection)) throw new IOException("unsupported HTTP connection");
         group.register(connection, generation);
         try {
            connection.setConnectTimeout(Math.max(1, connectTimeoutMs));
            connection.setReadTimeout(Math.max(1, readTimeoutMs));
            connection.setInstanceFollowRedirects(false);
            if (userAgent != null && !userAgent.isBlank()) connection.setRequestProperty("User-Agent", userAgent);
            security.headers().forEach((key, value) -> connection.setRequestProperty(key, value));

            int status = connection.getResponseCode();
            if (!group.isCurrent(generation)) throw new RequestCancelledException();
            if (HttpSecurityPolicy.isRedirect(status)) {
               security = security.follow(connection.getHeaderField("Location"));
               continue;
            }

            long contentLength = connection.getContentLengthLong();
            int safeLimit = Math.max(1, maxResponseBytes);
            if (contentLength > safeLimit) throw new IOException("response too large: " + contentLength + " bytes");
            InputStream rawBody = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            byte[] body = rawBody == null ? new byte[0] : readBounded(rawBody, safeLimit, group, generation);
            Map<String, java.util.List<String>> responseHeaders = new LinkedHashMap<>();
            connection.getHeaderFields().forEach((key, value) -> {
               if (key != null && value != null) responseHeaders.put(key, java.util.List.copyOf(value));
            });
            return new Response(status, body, Collections.unmodifiableMap(responseHeaders), current);
         } finally {
            group.unregister(connection);
            connection.disconnect();
         }
      }
   }

   public static Response get(
      URI uri, RequestGroup group, long generation, int connectTimeoutMs, int readTimeoutMs,
      int maxResponseBytes, String userAgent
   ) throws IOException {
      return get(uri, group, generation, connectTimeoutMs, readTimeoutMs, maxResponseBytes, userAgent, Map.of());
   }

   private static byte[] readBounded(InputStream input, int limit, RequestGroup group, long generation) throws IOException {
      try (InputStream in = new BufferedInputStream(input); ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(limit, 8192))) {
         byte[] buffer = new byte[8192];
         int total = 0;
         for (;;) {
            if (!group.isCurrent(generation)) throw new RequestCancelledException();
            int read = in.read(buffer);
            if (read < 0) break;
            total += read;
            if (total > limit) throw new IOException("response too large");
            out.write(buffer, 0, read);
         }
         return out.toByteArray();
      }
   }


   public record Response(int status, byte[] body, Map<String, java.util.List<String>> headers, URI finalUri) {
      public Response {
         body = body == null ? new byte[0] : body;
         headers = headers == null ? Map.of() : headers;
         finalUri = finalUri == null ? URI.create("about:blank") : finalUri;
      }
      public String utf8() { return new String(this.body, StandardCharsets.UTF_8); }
      public String header(String name) {
         if (name == null || name.isBlank()) return "";
         for (Map.Entry<String, java.util.List<String>> entry : this.headers.entrySet()) {
            if (!name.equalsIgnoreCase(entry.getKey()) || entry.getValue().isEmpty()) continue;
            return Objects.toString(entry.getValue().get(0), "");
         }
         return "";
      }
      public boolean ok() { return this.status >= 200 && this.status < 300; }
   }

   /** Cancellation domain for one provider/service. cancel() disconnects all active requests. */
   public static final class RequestGroup {
      private final AtomicLong generation = new AtomicLong();
      private final Set<HttpURLConnection> active = ConcurrentHashMap.newKeySet();

      public long generation() { return this.generation.get(); }
      public boolean isCurrent(long token) { return token == this.generation.get() && !Thread.currentThread().isInterrupted(); }

      public void cancel() {
         this.generation.incrementAndGet();
         for (HttpURLConnection connection : this.active) connection.disconnect();
         this.active.clear();
      }

      private void register(HttpURLConnection connection, long token) throws RequestCancelledException {
         if (!this.isCurrent(token)) throw new RequestCancelledException();
         this.active.add(connection);
         if (!this.isCurrent(token)) {
            this.active.remove(connection);
            connection.disconnect();
            throw new RequestCancelledException();
         }
      }

      private void unregister(HttpURLConnection connection) { this.active.remove(connection); }
      public int activeCount() { return this.active.size(); }
   }

   public static final class RequestCancelledException extends IOException {
      public RequestCancelledException() { super("request canceled"); }
   }
}
