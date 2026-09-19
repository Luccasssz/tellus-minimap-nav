package com.yucareux.tellusminimap.client.atlas;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Optional in-game video runtime SPI.
 *
 * <p>The core minimap deliberately does not bundle a native codec stack. A companion runtime can
 * register an implementation with {@link java.util.ServiceLoader}. Implementations must not fetch
 * or decode the remote stream from {@link #open} alone; media transfer starts only after the user
 * explicitly calls {@link Session#play()}, so encyclopedia videos never autoplay.</p>
 */
public interface TellusVideoBackend {
   /** Stable backend id for diagnostics. */
   String id();

   /** Whether this runtime is usable on the current machine. */
   boolean available();

   /** Whether this backend understands this particular media reference. */
   default boolean supports(GeoVideo video) { return video != null && video.playable(); }

   /**
    * Create a session. This is metadata/setup only; do not start playback or network transfer here.
    */
   Session open(GeoVideo video, String requestedSubtitleLanguage) throws Exception;

      interface Session extends AutoCloseable {
      /** Called once per client tick while the player screen is open. */
      default void tick() {}

      /**
       * Render the current decoded frame inside the requested rectangle.
       * @return true when a decoded video frame was drawn, false while buffering/no frame is ready.
       */
      boolean extractRenderState(GuiGraphicsExtractor graphics, int x, int y, int width, int height, float partialTick);

      /**
       * Begin/resume playback. This is the only call that may start video-stream download or decoder
       * work. Implementations must treat subtitle selection performed before the first play call as
       * metadata only and defer remote subtitle transfer until playback has been explicitly started.
       */
      void play();

      /** Pause without closing the in-game screen. */
      void pause();

      boolean playing();

      /** Best-effort current position; 0 is acceptable while opening. */
      long positionMillis();

      /** Best-effort media duration; 0 means unknown. */
      long durationMillis();

      /** Optional backend status such as buffering/decoder errors. */
      default Component status() { return Component.empty(); }

      /** Switch an existing subtitle track. Empty means subtitles off. */
      default void setSubtitleLanguage(String language) {}

      /**
       * Select a concrete subtitle track. Backends that understand track URLs should override this
       * method; the compatibility default keeps language-only backends working. Before the first
       * explicit {@link #play()} this call must be selection-only and must not fetch the remote
       * subtitle URL. While playback is already active the backend may fetch/apply it immediately.
       */
      default void setSubtitleTrack(GeoVideo.SubtitleTrack track) {
         this.setSubtitleLanguage(track == null ? "" : track.language());
      }

      /** Current subtitle text, already timed to the current frame. */
      default Component subtitle() { return Component.empty(); }

      @Override
      void close();
   }
}
