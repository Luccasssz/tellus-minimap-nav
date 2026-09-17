package com.yucareux.tellusminimap.world.data.source;

import java.io.IOException;

/** Structured geocoding failure used by the client to distinguish offline, timeout and rate limits. */
public final class GeocoderException extends IOException {
   private final Reason reason;
   private final int httpStatus;

   public GeocoderException(Reason reason, String message) {
      this(reason, 0, message, null);
   }

   public GeocoderException(Reason reason, int httpStatus, String message) {
      this(reason, httpStatus, message, null);
   }

   public GeocoderException(Reason reason, String message, Throwable cause) {
      this(reason, 0, message, cause);
   }

   public GeocoderException(Reason reason, int httpStatus, String message, Throwable cause) {
      super(message, cause);
      this.reason = reason == null ? Reason.UNKNOWN : reason;
      this.httpStatus = httpStatus;
   }

   public Reason reason() {
      return this.reason;
   }

   public int httpStatus() {
      return this.httpStatus;
   }

   public enum Reason {
      OFFLINE,
      TIMEOUT,
      RATE_LIMITED,
      SERVER_ERROR,
      HTTP_ERROR,
      CANCELLED,
      INVALID_RESPONSE,
      UNKNOWN
   }
}
