package com.yucareux.tellusminimap.runtime;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Loader-neutral scheduler for non-tile client data work.
 *
 * <p>The worker pools are shared and bounded, while each provider can use a keyed serial lane to
 * preserve its previous one-request-at-a-time behavior. Tile downloads intentionally do not use
 * this scheduler because their queue needs viewport priority and explicit off-screen cancellation.</p>
 */
public final class DataAsyncScheduler {
   private static final ScheduledThreadPoolExecutor TIMER = createTimer();
   private static final ThreadPoolExecutor INTERACTIVE = createPool(
      "tellus-minimap-data-interactive-%d",
      intProperty("tellusminimap.async.interactiveThreads", 3, 1, 8),
      intProperty("tellusminimap.async.interactiveQueue", 48, 8, 256)
   );
   private static final ThreadPoolExecutor REVERSE_GEOCODING = createPool(
      "tellus-minimap-data-reverse-%d",
      intProperty("tellusminimap.async.reverseThreads", 2, 1, 4),
      intProperty("tellusminimap.async.reverseQueue", 16, 4, 64)
   );
   private static final ThreadPoolExecutor BACKGROUND = createPool(
      "tellus-minimap-data-background-%d",
      intProperty("tellusminimap.async.backgroundThreads", 2, 1, 6),
      intProperty("tellusminimap.async.backgroundQueue", 32, 8, 256)
   );
   private static final Map<String, SerialExecutor> INTERACTIVE_LANES = new ConcurrentHashMap<>();
   private static final Map<String, SerialExecutor> REVERSE_LANES = new ConcurrentHashMap<>();
   private static final Map<String, SerialExecutor> BACKGROUND_LANES = new ConcurrentHashMap<>();
   private static final Map<String, LatestOnlyExecutor> LATEST_INTERACTIVE_LANES = new ConcurrentHashMap<>();
   private static final long SERIAL_BACKEND_RETRY_MILLIS = 25L;
   private static final long SERIAL_BACKEND_MAX_RETRY_MILLIS = 400L;

   private DataAsyncScheduler() {}

   public static Future<?> submitInteractive(Runnable task) {
      Objects.requireNonNull(task, "task");
      return INTERACTIVE.submit(task);
   }

   public static <T> Future<T> submitInteractive(Callable<T> task) {
      Objects.requireNonNull(task, "task");
      return INTERACTIVE.submit(task);
   }

   public static Future<?> submitBackground(Runnable task) {
      Objects.requireNonNull(task, "task");
      return BACKGROUND.submit(task);
   }

   public static <T> Future<T> submitBackground(Callable<T> task) {
      Objects.requireNonNull(task, "task");
      return BACKGROUND.submit(task);
   }

   public static Executor interactiveExecutor() { return INTERACTIVE; }
   public static Executor reverseGeocodingExecutor() { return REVERSE_GEOCODING; }
   public static Executor backgroundExecutor() { return BACKGROUND; }

   public static SerialExecutor serialInteractive(String key) {
      String normalized = normalizedKey(key);
      return INTERACTIVE_LANES.computeIfAbsent(normalized, ignored -> new SerialExecutor(INTERACTIVE));
   }

   /** Network-isolated lane for reverse geocoders, which commonly spend seconds in socket timeouts. */
   public static SerialExecutor serialReverseGeocoding(String key) {
      String normalized = normalizedKey(key);
      return REVERSE_LANES.computeIfAbsent(normalized, ignored -> new SerialExecutor(REVERSE_GEOCODING));
   }

   public static SerialExecutor serialBackground(String key) {
      String normalized = normalizedKey(key);
      return BACKGROUND_LANES.computeIfAbsent(normalized, ignored -> new SerialExecutor(BACKGROUND));
   }

   /**
    * A one-at-a-time lane which retains at most the newest task waiting behind active work.
    * Replaced tasks are completed exceptionally, so callers never receive a hanging future.
    */
   public static LatestOnlyExecutor latestInteractive(String key) {
      String normalized = normalizedKey(key);
      return LATEST_INTERACTIVE_LANES.computeIfAbsent(normalized, ignored -> new LatestOnlyExecutor(INTERACTIVE));
   }

   public static ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
      Objects.requireNonNull(task, "task");
      TimeUnit safeUnit = unit == null ? TimeUnit.MILLISECONDS : unit;
      return TIMER.schedule(task, Math.max(0L, delay), safeUnit);
   }

   public static void purgeCancelled() {
      INTERACTIVE.purge();
      REVERSE_GEOCODING.purge();
      BACKGROUND.purge();
      TIMER.purge();
   }

   static int interactiveQueueSize() { return INTERACTIVE.getQueue().size(); }
   static int reverseGeocodingQueueSize() { return REVERSE_GEOCODING.getQueue().size(); }
   static int backgroundQueueSize() { return BACKGROUND.getQueue().size(); }

   private static String normalizedKey(String key) {
      String value = key == null ? "" : key.trim();
      if (value.isEmpty()) throw new IllegalArgumentException("serial lane key cannot be blank");
      return value;
   }

   private static ScheduledThreadPoolExecutor createTimer() {
      ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(
         1, namedFactory("tellus-minimap-data-timer-%d"), new ThreadPoolExecutor.AbortPolicy()
      );
      executor.setRemoveOnCancelPolicy(true);
      executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
      executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
      return executor;
   }

   private static ThreadPoolExecutor createPool(String nameFormat, int threads, int queueCapacity) {
      ThreadPoolExecutor executor = new ThreadPoolExecutor(
         threads, threads, 20L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queueCapacity),
         namedFactory(nameFormat), new ThreadPoolExecutor.AbortPolicy()
      );
      executor.allowCoreThreadTimeOut(true);
      return executor;
   }

   private static ThreadFactory namedFactory(String format) {
      AtomicInteger counter = new AtomicInteger();
      return runnable -> {
         Thread thread = new Thread(runnable, String.format(format, counter.incrementAndGet()));
         thread.setDaemon(true);
         return thread;
      };
   }

   private static int intProperty(String key, int fallback, int min, int max) {
      try {
         return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(key, Integer.toString(fallback)))));
      } catch (RuntimeException ignored) {
         return fallback;
      }
   }

   /**
    * FIFO serial lane backed by a shared bounded worker pool. A lane never runs more than one task
    * concurrently, but different lanes may run in parallel. Queue capacity is bounded to avoid an
    * unbounded provider-local backlog if a remote service stalls.
    */
   public static final class SerialExecutor implements Executor {
      private final Executor backend;
      private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
      private final int capacity;
      private Runnable active;
      private boolean retryScheduled;
      private int backendRejectionStreak;

      SerialExecutor(Executor backend) {
         this.backend = Objects.requireNonNull(backend, "backend");
         this.capacity = intProperty("tellusminimap.async.serialQueue", 12, 2, 128);
      }

      @Override
      public synchronized void execute(Runnable command) {
         Objects.requireNonNull(command, "command");
         int pending = this.queue.size() + (this.active == null ? 0 : 1);
         if (pending >= this.capacity) throw new RejectedExecutionException("serial data lane is full");
         this.queue.offer(() -> {
            try { command.run(); }
            finally { this.taskFinished(); }
         });
         if (this.active == null && !this.retryScheduled) this.scheduleNext();
      }

      public <T> Future<T> submit(Callable<T> callable) {
         FutureTask<T> task = new FutureTask<>(Objects.requireNonNull(callable, "callable"));
         this.execute(task);
         return task;
      }

      public Future<?> submit(Runnable runnable) {
         FutureTask<Void> task = new FutureTask<>(Objects.requireNonNull(runnable, "runnable"), null);
         this.execute(task);
         return task;
      }

      public synchronized int queuedTaskCount() { return this.queue.size(); }

      private synchronized void taskFinished() {
         this.active = null;
         this.scheduleNext();
      }

      private synchronized void scheduleNext() {
         if (this.active != null || this.retryScheduled) return;
         this.active = this.queue.pollFirst();
         if (this.active == null) return;
         try {
            this.backend.execute(this.active);
            this.backendRejectionStreak = 0;
         } catch (RejectedExecutionException rejected) {
            // The lane already accepted this task into its own bounded FIFO queue. A transient
            // rejection from the shared worker pool must not silently lose that accepted task or
            // leave a FutureTask permanently incomplete. Preserve FIFO order and retry shortly.
            this.queue.addFirst(this.active);
            this.active = null;
            int shift = Math.min(4, this.backendRejectionStreak++);
            long delayMillis = Math.min(SERIAL_BACKEND_MAX_RETRY_MILLIS, SERIAL_BACKEND_RETRY_MILLIS << shift);
            this.scheduleBackendRetry(delayMillis);
         }
      }

      private void scheduleBackendRetry(long delayMillis) {
         if (this.retryScheduled) return;
         this.retryScheduled = true;
         TIMER.schedule(() -> {
            synchronized (SerialExecutor.this) {
               SerialExecutor.this.retryScheduled = false;
            }
            SerialExecutor.this.scheduleNext();
         }, Math.max(SERIAL_BACKEND_RETRY_MILLIS, delayMillis), TimeUnit.MILLISECONDS);
      }
   }

   public static final class LatestOnlyExecutor {
      private final Executor backend;
      private LatestTask<?> active;
      private LatestTask<?> pending;
      private boolean retryScheduled;

      LatestOnlyExecutor(Executor backend) {
         this.backend = Objects.requireNonNull(backend, "backend");
      }

      public <T> java.util.concurrent.CompletableFuture<T> submit(Supplier<T> supplier) {
         Objects.requireNonNull(supplier, "supplier");
         LatestTask<T> task = new LatestTask<>(supplier, this::taskFinished);
         synchronized (this) {
            if (this.pending != null) this.pending.cancelBeforeRun();
            this.pending = task;
            if (this.active == null && !this.retryScheduled) this.scheduleNext();
         }
         return task.future;
      }

      public synchronized int queuedTaskCount() { return this.pending == null ? 0 : 1; }

      private synchronized void taskFinished(LatestTask<?> completed) {
         if (this.active == completed) this.active = null;
         this.scheduleNext();
      }

      private synchronized void scheduleNext() {
         if (this.active != null || this.retryScheduled || this.pending == null) return;
         this.active = this.pending;
         this.pending = null;
         try {
            this.backend.execute(this.active);
         } catch (RejectedExecutionException rejected) {
            LatestTask<?> rejectedTask = this.active;
            this.active = null;
            if (this.pending == null) this.pending = rejectedTask;
            else rejectedTask.cancelBeforeRun();
            this.retryScheduled = true;
            TIMER.schedule(() -> {
               synchronized (LatestOnlyExecutor.this) {
                  LatestOnlyExecutor.this.retryScheduled = false;
                  LatestOnlyExecutor.this.scheduleNext();
               }
            }, SERIAL_BACKEND_RETRY_MILLIS, TimeUnit.MILLISECONDS);
         }
      }
   }

   private static final class LatestTask<T> implements Runnable {
      private final Supplier<T> supplier;
      private final java.util.function.Consumer<LatestTask<?>> completion;
      private final java.util.concurrent.CompletableFuture<T> future = new java.util.concurrent.CompletableFuture<>();

      private LatestTask(Supplier<T> supplier, java.util.function.Consumer<LatestTask<?>> completion) {
         this.supplier = supplier;
         this.completion = completion;
      }

      @Override
      public void run() {
         try {
            if (!this.future.isDone()) this.future.complete(this.supplier.get());
         } catch (Throwable error) {
            this.future.completeExceptionally(error);
         } finally {
            this.completion.accept(this);
         }
      }

      private void cancelBeforeRun() {
         this.future.completeExceptionally(new java.util.concurrent.CancellationException("replaced by newer data request"));
      }
   }
}
