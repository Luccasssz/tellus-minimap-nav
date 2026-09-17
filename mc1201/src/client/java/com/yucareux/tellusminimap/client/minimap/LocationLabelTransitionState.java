package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.geo.AddressLabel;
import java.util.Locale;

/**
 * Small presentation state machine for minimap place-name changes.
 *
 * <p>The renderer deliberately does not own transition timing anymore. Keeping the state here makes
 * progressive reverse-geocoder updates behave like one continuous visual stream: a delayed provider
 * repair gets a short cross-fade, a real place change gets a slightly longer one, and a third update
 * arriving mid-transition starts from whichever label is currently visually dominant instead of
 * resurrecting text that has already faded away.</p>
 */
final class LocationLabelTransitionState {
   static final long PLACE_CHANGE_NANOS = 260_000_000L;
   static final long PROVIDER_REPAIR_NANOS = 180_000_000L;
   static final long FIRST_APPEARANCE_NANOS = 200_000_000L;

   private String outgoingText = "";
   private String targetText = "";
   private AddressLabel outgoingLabel = AddressLabel.empty();
   private AddressLabel targetLabel = AddressLabel.empty();
   private float outgoingStartAlpha = 1.0F;
   private long transitionStartNanos;
   private long transitionDurationNanos;
   private Kind kind = Kind.NONE;

   Snapshot update(AddressLabel nextLabel, long nowNanos, boolean reducedMotion) {
      AddressLabel safeNext = nextLabel == null ? AddressLabel.empty() : nextLabel;
      String nextText = safeNext.hasAddress() ? safeNext.minimapText() : "";
      if (nextText.isBlank()) {
         clear();
         return Snapshot.empty();
      }

      Snapshot current = snapshot(nowNanos, reducedMotion);
      if (current.active() && !nextText.equals(this.targetText)) {
         // Finish the current visual transition before accepting another provider correction. The
         // resolver may continue changing candidates in the background, but presentation gets one
         // stable destination at a time instead of restarting mid-frame.
         return current;
      }
      if (nextText.equals(this.targetText)) {
         // Provider metadata can improve while the visible compact label stays identical. Keep the
         // freshest identity metadata without replaying a pointless animation.
         this.targetLabel = safeNext;
         return current;
      }

      if (reducedMotion) {
         settleImmediately(safeNext, nextText);
         return snapshot(nowNanos, true);
      }

      String sourceText;
      AddressLabel sourceLabel;
      float sourceAlpha;
      if (current.active()) {
         sourceText = dominantText(current);
         if (sourceText.equals(current.targetText())) {
            sourceLabel = this.targetLabel;
            sourceAlpha = current.targetAlpha();
         } else {
            sourceLabel = this.outgoingLabel;
            sourceAlpha = current.outgoingAlpha();
         }
      } else {
         sourceText = this.targetText;
         sourceLabel = this.targetLabel;
         sourceAlpha = sourceText.isBlank() ? 0.0F : 1.0F;
      }

      if (sourceText.equals(nextText)) {
         settleImmediately(safeNext, nextText);
         return snapshot(nowNanos, false);
      }

      this.outgoingText = sourceText;
      this.outgoingLabel = sourceLabel == null ? AddressLabel.empty() : sourceLabel;
      this.outgoingStartAlpha = clamp01(sourceAlpha);
      this.targetText = nextText;
      this.targetLabel = safeNext;
      this.kind = sourceText.isBlank()
         ? Kind.FIRST_APPEARANCE
         : isProviderRepair(this.outgoingLabel, this.targetLabel) ? Kind.PROVIDER_REPAIR : Kind.PLACE_CHANGE;
      this.transitionDurationNanos = durationNanos(this.kind);
      this.transitionStartNanos = nowNanos;
      return snapshot(nowNanos, false);
   }

   Snapshot snapshot(long nowNanos, boolean reducedMotion) {
      if (this.targetText.isBlank()) return Snapshot.empty();
      if (reducedMotion || this.kind == Kind.NONE || this.transitionDurationNanos <= 0L) {
         finalizeTransition();
         return settledSnapshot();
      }

      long elapsed = Math.max(0L, nowNanos - this.transitionStartNanos);
      float linear = clamp01((float)((double)elapsed / (double)this.transitionDurationNanos));
      float eased = smootherStep(linear);
      if (linear >= 1.0F) {
         finalizeTransition();
         return settledSnapshot();
      }

      // Text uses frame-time opacity rather than tick-stepped geometry. A real replacement has a
      // small overlap: the old name starts fading first, then the new name gains opacity while it
      // slides in. First appearance is a plain eased fade, so cached names do not look delayed.
      float outgoingAlpha;
      float targetAlpha;
      if (this.kind == Kind.FIRST_APPEARANCE) {
         outgoingAlpha = 0.0F;
         targetAlpha = smootherStep(linear);
      } else {
         float outgoingProgress = clamp01((linear - 0.04F) / 0.78F);
         float incomingProgress = clamp01((linear - 0.10F) / 0.78F);
         outgoingAlpha = this.outgoingText.isBlank() ? 0.0F
            : this.outgoingStartAlpha * (1.0F - smootherStep(outgoingProgress));
         targetAlpha = smootherStep(incomingProgress);
      }
      float panelAlpha = this.kind == Kind.FIRST_APPEARANCE ? targetAlpha : 1.0F;
      return new Snapshot(
         this.outgoingText,
         this.targetText,
         outgoingAlpha,
         targetAlpha,
         panelAlpha,
         linear,
         true,
         this.kind
      );
   }

   void clear() {
      this.outgoingText = "";
      this.targetText = "";
      this.outgoingLabel = AddressLabel.empty();
      this.targetLabel = AddressLabel.empty();
      this.outgoingStartAlpha = 1.0F;
      this.transitionStartNanos = 0L;
      this.transitionDurationNanos = 0L;
      this.kind = Kind.NONE;
   }

   private void settleImmediately(AddressLabel label, String text) {
      this.outgoingText = "";
      this.outgoingLabel = AddressLabel.empty();
      this.outgoingStartAlpha = 1.0F;
      this.targetText = text;
      this.targetLabel = label;
      this.transitionDurationNanos = 0L;
      this.kind = Kind.NONE;
   }

   private void finalizeTransition() {
      this.outgoingText = "";
      this.outgoingLabel = AddressLabel.empty();
      this.outgoingStartAlpha = 1.0F;
      this.transitionDurationNanos = 0L;
      this.kind = Kind.NONE;
   }

   private Snapshot settledSnapshot() {
      return new Snapshot("", this.targetText, 0.0F, 1.0F, 1.0F, 1.0F, false, Kind.NONE);
   }

   private static String dominantText(Snapshot snapshot) {
      if (snapshot == null) return "";
      if (snapshot.targetAlpha() >= snapshot.outgoingAlpha() && !snapshot.targetText().isBlank()) {
         return snapshot.targetText();
      }
      return snapshot.outgoingText();
   }

   private static boolean isProviderRepair(AddressLabel previous, AddressLabel next) {
      if (previous == null || next == null || !previous.hasAddress() || !next.hasAddress()) return false;
      String first = provider(previous);
      String second = provider(next);
      if (!first.startsWith("photon") || !second.startsWith("nominatim")) return false;

      // Do not call a cross-country movement a repair merely because the provider order matches.
      if (!previous.country().isBlank() && !next.country().isBlank()
         && !same(previous.country(), next.country())) return false;
      return true;
   }

   private static String provider(AddressLabel label) {
      String value = label == null ? "" : label.provider();
      return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
   }

   private static boolean same(String left, String right) {
      return normalize(left).equals(normalize(right));
   }

   private static String normalize(String value) {
      return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s._-]+", "");
   }

   private static long durationNanos(Kind kind) {
      return switch (kind) {
         case FIRST_APPEARANCE -> FIRST_APPEARANCE_NANOS;
         case PROVIDER_REPAIR -> PROVIDER_REPAIR_NANOS;
         case PLACE_CHANGE -> PLACE_CHANGE_NANOS;
         case NONE -> 0L;
      };
   }

   private static float smootherStep(float value) {
      float t = clamp01(value);
      return t * t * t * (t * (t * 6.0F - 15.0F) + 10.0F);
   }

   private static float clamp01(float value) {
      return Math.max(0.0F, Math.min(1.0F, value));
   }

   enum Kind {
      NONE,
      FIRST_APPEARANCE,
      PROVIDER_REPAIR,
      PLACE_CHANGE
   }

   record Snapshot(
      String outgoingText,
      String targetText,
      float outgoingAlpha,
      float targetAlpha,
      float panelAlpha,
      float progress,
      boolean active,
      Kind kind
   ) {
      static Snapshot empty() {
         return new Snapshot("", "", 0.0F, 0.0F, 0.0F, 1.0F, false, Kind.NONE);
      }

      boolean visible() {
         return !this.outgoingText.isBlank() || !this.targetText.isBlank();
      }
   }
}
