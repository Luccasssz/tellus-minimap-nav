package com.yucareux.tellusminimap.diagnostics;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.yucareux.tellusminimap.TellusMinimap;
import java.io.BufferedWriter;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import com.yucareux.tellusminimap.common.runtime.RuntimePaths;

/**
 * Shared runtime diagnostics center for Tellus network data, caches and asynchronous jobs.
 *
 * <p>The in-memory ring is bounded. JSONL writes are serialized on one daemon thread. Sensitive
 * query parameters and bearer-like values are redacted before either sink receives an event.</p>
 */
public final class DataSourceDiagnostics {
   private static final int RING_CAPACITY = intProperty("tellusminimap.diagnostics.ringCapacity", 800, 100, 10000);
   private static final int WRITER_QUEUE_CAPACITY = intProperty("tellusminimap.diagnostics.writerQueueCapacity", 256, 32, 4096);
   private static final long DUPLICATE_WINDOW_MILLIS = 5000L;
   private static final Pattern SECRET_PARAMETER = Pattern.compile(
      "(?i)(token|key|api[_-]?key|access[_-]?token|authorization|signature|sig)=([^&\\s]+)"
   );
   private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+\\-/=]+");
   private static final DataSourceDiagnostics INSTANCE = new DataSourceDiagnostics();

   private final Gson gson = new GsonBuilder()
      .disableHtmlEscaping()
      .registerTypeAdapter(Instant.class, (JsonSerializer<Instant>)(value, type, context) -> new JsonPrimitive(value.toString()))
      .create();
   private final Deque<DataSourceEvent> ring = new ArrayDeque<>(RING_CAPACITY);
   private final AtomicLong requestIds = new AtomicLong();
   private final Map<String, DuplicateState> duplicateStates = new ConcurrentHashMap<>();
   private final ExecutorService writer;
   private final Path logFile;
   private volatile boolean closed;

   private DataSourceDiagnostics() {
      this.logFile = RuntimePaths.gameDir().resolve("tellus-minimap/logs/data-sources.jsonl");
      ThreadFactory factory = runnable -> {
         Thread thread = new Thread(runnable, "tellus-minimap-diagnostics-writer");
         thread.setDaemon(true);
         return thread;
      };
      ThreadPoolExecutor boundedWriter = new ThreadPoolExecutor(
         1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(WRITER_QUEUE_CAPACITY), factory,
         new ThreadPoolExecutor.DiscardOldestPolicy()
      );
      boundedWriter.prestartCoreThread();
      this.writer = boundedWriter;
   }

   public static DataSourceDiagnostics get() {
      return INSTANCE;
   }

   public long nextRequestId() {
      return this.requestIds.incrementAndGet();
   }

   public Span start(DataSourceKind source, String operation, String subject) {
      return this.start(source, operation, subject, this.nextRequestId());
   }

   public Span start(DataSourceKind source, String operation, String subject, long requestId) {
      Span span = new Span(this, source, operation, requestId, sanitize(subject), System.nanoTime());
      this.record(new DataSourceEvent(
         Instant.now(), source, operation, requestId, subject, "", 0, 0L, 0L,
         DataSourceOutcome.STARTED, "", ""
      ));
      return span;
   }

   public void record(DataSourceEvent event) {
      if (event == null || this.closed) {
         return;
      }

      DataSourceEvent sanitized = sanitize(event);
      if (shouldAggregate(sanitized)) {
         return;
      }

      synchronized (this.ring) {
         while (this.ring.size() >= RING_CAPACITY) {
            this.ring.removeFirst();
         }
         this.ring.addLast(sanitized);
      }

      if (shouldPersist(sanitized)) {
         try {
            this.writer.execute(() -> this.append(sanitized));
         } catch (RejectedExecutionException ignored) {
            // A shutdown race must never break a game/network thread.
         }
      }
   }

   public List<DataSourceEvent> snapshot() {
      synchronized (this.ring) {
         return List.copyOf(this.ring);
      }
   }

   public List<DataSourceEvent> latest(int maximum) {
      int limit = Math.max(0, maximum);
      synchronized (this.ring) {
         int skip = Math.max(0, this.ring.size() - limit);
         List<DataSourceEvent> result = new ArrayList<>(Math.min(limit, this.ring.size()));
         int index = 0;
         for (DataSourceEvent event : this.ring) {
            if (index++ >= skip) {
               result.add(event);
            }
         }
         return List.copyOf(result);
      }
   }

   /** Aggregate recent terminal events for a source and optional subject prefix. */
   public DataSourceHealthSnapshot health(DataSourceKind source, String subjectPrefix) {
      DataSourceKind expected = Objects.requireNonNullElse(source, DataSourceKind.GENERAL);
      String prefix = subjectPrefix == null ? "" : subjectPrefix;
      List<DataSourceEvent> events = this.snapshot();
      Instant now = Instant.now();
      Instant recentCutoff = now.minusSeconds(120L);
      Instant lastSuccess = null;
      Instant lastFailure = null;
      Instant lastEvent = null;
      DataSourceEvent latestFailure = null;
      int recentFailures = 0;

      for (DataSourceEvent event : events) {
         if (event.source() != expected || (!prefix.isEmpty() && !event.subject().startsWith(prefix))) continue;
         if (event.outcome() == DataSourceOutcome.STARTED || event.outcome() == DataSourceOutcome.CANCELLED
            || event.outcome() == DataSourceOutcome.CACHE_HIT || event.outcome() == DataSourceOutcome.CACHE_MISS) continue;
         lastEvent = newer(lastEvent, event.timestamp());
         if (event.outcome() == DataSourceOutcome.SUCCESS) {
            // A disk-cache hit proves cached data is readable, not that the remote provider is healthy.
            if (!"disk".equalsIgnoreCase(event.cacheStatus())) lastSuccess = newer(lastSuccess, event.timestamp());
            continue;
         }
         lastFailure = newer(lastFailure, event.timestamp());
         if (latestFailure == null || event.timestamp().isAfter(latestFailure.timestamp())) latestFailure = event;
         if (!event.timestamp().isBefore(recentCutoff)) recentFailures++;
      }

      if (lastSuccess != null && (lastFailure == null || !lastSuccess.isBefore(lastFailure))) {
         return new DataSourceHealthSnapshot(DataSourceHealth.HEALTHY, lastSuccess, lastFailure, lastEvent, recentFailures, 0, "");
      }
      if (latestFailure == null) {
         return new DataSourceHealthSnapshot(DataSourceHealth.UNKNOWN, lastSuccess, lastFailure, lastEvent, 0, 0, "");
      }

      DataSourceHealth health = switch (latestFailure.outcome()) {
         case AUTH_REQUIRED -> DataSourceHealth.AUTH_REQUIRED;
         case RATE_LIMITED -> DataSourceHealth.RATE_LIMITED;
         case UNAVAILABLE, TIMEOUT, IO_ERROR -> recentFailures >= 3 ? DataSourceHealth.UNAVAILABLE : DataSourceHealth.DEGRADED;
         case HTTP_ERROR, INVALID_DATA, FAILED -> DataSourceHealth.DEGRADED;
         default -> DataSourceHealth.UNKNOWN;
      };
      return new DataSourceHealthSnapshot(
         health, lastSuccess, lastFailure, lastEvent, recentFailures, latestFailure.httpStatus(),
         latestFailure.message().isBlank() ? latestFailure.errorType() : latestFailure.message()
      );
   }

   /** Remove stale health history after credentials/configuration change without touching the disk log. */
   public void clearMatching(DataSourceKind source, String subjectPrefix) {
      DataSourceKind expected = Objects.requireNonNullElse(source, DataSourceKind.GENERAL);
      String prefix = subjectPrefix == null ? "" : subjectPrefix;
      synchronized (this.ring) {
         this.ring.removeIf(event -> event.source() == expected && (prefix.isEmpty() || event.subject().startsWith(prefix)));
      }
      this.duplicateStates.clear();
   }

   private static Instant newer(Instant a, Instant b) {
      if (a == null) return b;
      if (b == null) return a;
      return b.isAfter(a) ? b : a;
   }

   public Path logFile() {
      return this.logFile;
   }

   public String summary(int maximum) {
      StringBuilder output = new StringBuilder();
      for (DataSourceEvent event : this.latest(maximum)) {
         output.append(event.timestamp()).append(" | ")
            .append(event.source()).append(" | ")
            .append(event.operation()).append(" | ")
            .append(event.outcome());
         if (!event.subject().isBlank()) output.append(" | ").append(event.subject());
         if (!event.message().isBlank()) output.append(" | ").append(event.message());
         output.append('\n');
      }
      return output.toString();
   }

   public void clearMemory() {
      synchronized (this.ring) {
         this.ring.clear();
      }
      this.duplicateStates.clear();
   }

   public void close() {
      this.closed = true;
      this.writer.shutdown();
   }

   private boolean shouldAggregate(DataSourceEvent event) {
      if (event.outcome() == DataSourceOutcome.STARTED || event.outcome() == DataSourceOutcome.SUCCESS) {
         return false;
      }
      String key = event.source() + "|" + event.operation() + "|" + event.outcome() + "|" + event.errorType() + "|" + event.message();
      long now = System.currentTimeMillis();
      DuplicateState state = this.duplicateStates.compute(key, (ignored, previous) -> {
         if (previous == null || now - previous.windowStartedMillis > DUPLICATE_WINDOW_MILLIS) {
            return new DuplicateState(now, now, 1L);
         }
         return new DuplicateState(previous.windowStartedMillis, now, previous.count + 1L);
      });
      if (this.duplicateStates.size() > RING_CAPACITY * 4) {
         this.duplicateStates.entrySet().removeIf(entry -> now - entry.getValue().lastTimestampMillis > DUPLICATE_WINDOW_MILLIS * 4L);
      }
      return state.count > 1L;
   }

   private static boolean shouldPersist(DataSourceEvent event) {
      return switch (event.outcome()) {
         case STARTED, SUCCESS, CACHE_HIT, CACHE_MISS, CANCELLED -> false;
         default -> true;
      };
   }

   private void rotateIfNeeded() throws IOException {
      long maxBytes = intProperty("tellusminimap.diagnostics.maxLogMiB", 10, 1, 100) * 1024L * 1024L;
      if (!Files.isRegularFile(this.logFile) || Files.size(this.logFile) < maxBytes) return;
      Path previous = this.logFile.resolveSibling(this.logFile.getFileName() + ".1");
      Files.deleteIfExists(previous);
      Files.move(this.logFile, previous);
   }

   private void append(DataSourceEvent event) {
      try {
         Files.createDirectories(Objects.requireNonNull(this.logFile.getParent(), "diagnosticsLogParent"));
         this.rotateIfNeeded();
         try (BufferedWriter writer = Files.newBufferedWriter(
            this.logFile,
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.APPEND
         )) {
            writer.write(this.gson.toJson(event));
            writer.newLine();
         }
      } catch (IOException | RuntimeException error) {
         TellusMinimap.LOGGER.debug("Failed to append Tellus data-source diagnostics", error);
      }
   }

   private static DataSourceEvent sanitize(DataSourceEvent event) {
      return new DataSourceEvent(
         event.timestamp(), event.source(), sanitize(event.operation()), event.requestId(), sanitize(event.subject()),
         sanitize(event.cacheStatus()), event.httpStatus(), event.durationMillis(), event.bytes(), event.outcome(),
         sanitize(event.errorType()), sanitize(event.message())
      );
   }

   public static String sanitize(String value) {
      if (value == null || value.isBlank()) {
         return value == null ? "" : value;
      }
      String result = SECRET_PARAMETER.matcher(value).replaceAll("$1=<redacted>");
      result = BEARER.matcher(result).replaceAll("Bearer <redacted>");
      try {
         URI uri = URI.create(result);
         if (uri.getScheme() != null && uri.getHost() != null) {
            String safeQuery = uri.getRawQuery();
            if (safeQuery != null) safeQuery = SECRET_PARAMETER.matcher(safeQuery).replaceAll("$1=<redacted>");
            result = new URI(uri.getScheme(), uri.getRawAuthority(), uri.getRawPath(), safeQuery, null).toString();
         }
      } catch (Exception ignored) {
      }
      return result.length() > 1024 ? result.substring(0, 1024) : result;
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }

   private record DuplicateState(long windowStartedMillis, long lastTimestampMillis, long count) {}

   public static final class Span implements AutoCloseable {
      private final DataSourceDiagnostics owner;
      private final DataSourceKind source;
      private final String operation;
      private final long requestId;
      private final String subject;
      private final long startedNanos;
      private String cacheStatus = "";
      private int httpStatus;
      private long bytes;
      private boolean finished;

      private Span(
         DataSourceDiagnostics owner,
         DataSourceKind source,
         String operation,
         long requestId,
         String subject,
         long startedNanos
      ) {
         this.owner = owner;
         this.source = Objects.requireNonNullElse(source, DataSourceKind.GENERAL);
         this.operation = operation == null ? "" : operation;
         this.requestId = requestId;
         this.subject = subject == null ? "" : subject;
         this.startedNanos = startedNanos;
      }

      public long requestId() {
         return this.requestId;
      }

      public Span cache(String status) {
         this.cacheStatus = status == null ? "" : status;
         return this;
      }

      public Span httpStatus(int status) {
         this.httpStatus = status;
         return this;
      }

      public Span bytes(long bytes) {
         this.bytes = Math.max(0L, bytes);
         return this;
      }

      public void success(String message) {
         this.finish(DataSourceOutcome.SUCCESS, null, message);
      }

      public void finish(DataSourceOutcome outcome, Throwable error, String message) {
         if (this.finished) return;
         this.finished = true;
         long durationMillis = Math.max(0L, (System.nanoTime() - this.startedNanos) / 1_000_000L);
         this.owner.record(new DataSourceEvent(
            Instant.now(), this.source, this.operation, this.requestId, this.subject, this.cacheStatus,
            this.httpStatus, durationMillis, this.bytes, Objects.requireNonNullElse(outcome, DataSourceOutcome.FAILED),
            error == null ? "" : error.getClass().getSimpleName(), message == null ? "" : message
         ));
      }

      @Override
      public void close() {
         if (!this.finished) {
            this.finish(DataSourceOutcome.SUCCESS, null, "");
         }
      }
   }
}
