package com.yucareux.tellusminimap.world.data.source;

/**
 * Small exponential backoff gate for external providers.
 *
 * <p>The gate is intentionally clock-agnostic: callers pass {@link System#nanoTime()} so tests can
 * exercise it deterministically and providers can share the same monotonic time source.</p>
 */
final class ProviderRetryBackoff {
   private final long baseDelayNanos;
   private final long maxDelayNanos;
   private int failures;
   private long nextAttemptNanos;

   ProviderRetryBackoff(long baseDelayNanos, long maxDelayNanos) {
      this.baseDelayNanos = Math.max(1L, baseDelayNanos);
      this.maxDelayNanos = Math.max(this.baseDelayNanos, maxDelayNanos);
   }

   synchronized boolean shouldAttempt(long nowNanos) {
      return this.failures == 0 || nowNanos >= this.nextAttemptNanos;
   }

   synchronized void recordFailure(long nowNanos) {
      this.failures = Math.min(30, this.failures + 1);
      int shift = Math.min(20, Math.max(0, this.failures - 1));
      long delay;
      if (shift >= 63 || this.baseDelayNanos > (Long.MAX_VALUE >> shift)) delay = this.maxDelayNanos;
      else delay = Math.min(this.maxDelayNanos, this.baseDelayNanos << shift);
      long candidate = nowNanos > Long.MAX_VALUE - delay ? Long.MAX_VALUE : nowNanos + delay;
      this.nextAttemptNanos = candidate;
   }

   synchronized void recordSuccess() {
      this.failures = 0;
      this.nextAttemptNanos = 0L;
   }

   synchronized int failures() { return this.failures; }
   synchronized long nextAttemptNanos() { return this.nextAttemptNanos; }
}
