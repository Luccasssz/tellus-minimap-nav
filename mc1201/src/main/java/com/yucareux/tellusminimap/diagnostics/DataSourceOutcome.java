package com.yucareux.tellusminimap.diagnostics;

public enum DataSourceOutcome {
   STARTED,
   SUCCESS,
   CACHE_HIT,
   CACHE_MISS,
   UNAVAILABLE,
   CANCELLED,
   TIMEOUT,
   RATE_LIMITED,
   AUTH_REQUIRED,
   HTTP_ERROR,
   INVALID_DATA,
   IO_ERROR,
   FAILED
}
