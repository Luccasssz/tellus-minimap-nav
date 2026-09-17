package com.yucareux.tellusminimap.client.runtime;

import com.yucareux.tellusminimap.runtime.DataAsyncScheduler;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * UI-facing compatibility facade over {@link DataAsyncScheduler}.
 *
 * <p>Search and debounce call sites keep their existing latest-only API without owning a second
 * process-wide timer or worker pool.</p>
 */
public final class ClientAsyncScheduler {
   private ClientAsyncScheduler() {}

   public static ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
      return DataAsyncScheduler.schedule(task, delay, unit);
   }

   public static LatestOnlyLane latestOnlyLane() { return new LatestOnlyLane(); }

   public static final class LatestOnlyLane implements AutoCloseable {
      private final AtomicBoolean closed = new AtomicBoolean();
      private volatile Future<?> current;

      public synchronized Future<?> submit(Runnable task) {
         if (this.closed.get()) throw new RejectedExecutionException("latest-only lane is closed");
         Future<?> previous = this.current;
         if (previous != null) previous.cancel(true);
         Future<?> future = DataAsyncScheduler.submitInteractive(task);
         this.current = future;
         return future;
      }

      public synchronized void cancel() {
         Future<?> future = this.current;
         this.current = null;
         if (future != null) future.cancel(true);
         DataAsyncScheduler.purgeCancelled();
      }

      @Override
      public void close() {
         if (!this.closed.compareAndSet(false, true)) return;
         this.cancel();
      }
   }
}
