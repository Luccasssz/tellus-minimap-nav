package com.yucareux.tellusminimap.diagnostics;

import java.time.Instant;
import java.util.Objects;

/** Immutable event safe to persist as JSON Lines and display in the in-game diagnostics screen. */
public record DataSourceEvent(
   Instant timestamp,
   DataSourceKind source,
   String operation,
   long requestId,
   String subject,
   String cacheStatus,
   int httpStatus,
   long durationMillis,
   long bytes,
   DataSourceOutcome outcome,
   String errorType,
   String message
) {
   public DataSourceEvent {
      timestamp = Objects.requireNonNullElseGet(timestamp, Instant::now);
      source = Objects.requireNonNullElse(source, DataSourceKind.GENERAL);
      operation = safe(operation);
      subject = safe(subject);
      cacheStatus = safe(cacheStatus);
      outcome = Objects.requireNonNullElse(outcome, DataSourceOutcome.FAILED);
      errorType = safe(errorType);
      message = safe(message);
   }

   private static String safe(String text) {
      return text == null ? "" : text;
   }
}
