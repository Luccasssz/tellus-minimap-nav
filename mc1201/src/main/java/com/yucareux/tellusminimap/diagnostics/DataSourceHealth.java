package com.yucareux.tellusminimap.diagnostics;

/** Aggregated availability state suitable for source selection and user-facing diagnostics. */
public enum DataSourceHealth {
   UNKNOWN,
   HEALTHY,
   DEGRADED,
   UNAVAILABLE,
   RATE_LIMITED,
   AUTH_REQUIRED
}
