package com.yucareux.tellusminimap.diagnostics;

import java.time.Instant;
import java.util.Objects;

/** Immutable roll-up of recent events for one logical source or source subject prefix. */
public record DataSourceHealthSnapshot(
   DataSourceHealth health,
   Instant lastSuccess,
   Instant lastFailure,
   Instant lastEvent,
   int recentFailures,
   int lastHttpStatus,
   String detail
) {
   public DataSourceHealthSnapshot {
      health = Objects.requireNonNullElse(health, DataSourceHealth.UNKNOWN);
      detail = detail == null ? "" : detail;
      recentFailures = Math.max(0, recentFailures);
   }

   public static DataSourceHealthSnapshot unknown() {
      return new DataSourceHealthSnapshot(DataSourceHealth.UNKNOWN, null, null, null, 0, 0, "");
   }
}
