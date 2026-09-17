package com.yucareux.tellusminimap.client.atlas;

import java.util.List;
import java.util.Objects;

/** Metadata only. Video bytes are never fetched until the user presses Play in the full encyclopedia. */
public record GeoVideo(
   String id,
   String title,
   String sourceName,
   String sourceUrl,
   String streamUrl,
   String language,
   long durationMillis,
   List<String> thumbnailUrls,
   List<SubtitleTrack> subtitles
) {
   public GeoVideo {
      id = Objects.requireNonNullElse(id, "");
      title = Objects.requireNonNullElse(title, "");
      sourceName = Objects.requireNonNullElse(sourceName, "");
      sourceUrl = Objects.requireNonNullElse(sourceUrl, "");
      streamUrl = Objects.requireNonNullElse(streamUrl, "");
      language = Objects.requireNonNullElse(language, "");
      durationMillis = Math.max(0L, durationMillis);
      thumbnailUrls = List.copyOf(Objects.requireNonNullElse(thumbnailUrls, List.of()));
      subtitles = List.copyOf(Objects.requireNonNullElse(subtitles, List.of()));
   }

   public boolean playable() { return !this.streamUrl.isBlank(); }

      public record SubtitleTrack(String language, String label, String url, boolean translated) {
      public SubtitleTrack {
         language = Objects.requireNonNullElse(language, "");
         label = Objects.requireNonNullElse(label, "");
         url = Objects.requireNonNullElse(url, "");
      }
   }
}
