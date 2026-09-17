package com.yucareux.tellusminimap.client.config;

/** How the encyclopedia discovers video metadata. No mode downloads third-party video bytes. */
public enum VideoDiscoveryMode {
   /** Open/reusable media first, YouTube official API when configured, then safe external search links. */
   SAFE_AUTO,
   /** Wikimedia/Atlas reusable media only. */
   OPEN_MEDIA_ONLY,
   /** YouTube Data API metadata when configured, otherwise open-media fallback. */
   YOUTUBE_API,
   /** Generate external search links only; no third-party search API calls. */
   LINKS_ONLY,
   /** Disable encyclopedia video discovery completely. */
   OFF;

   public VideoDiscoveryMode next() {
      VideoDiscoveryMode[] values = values();
      return values[(this.ordinal() + 1) % values.length];
   }
}
