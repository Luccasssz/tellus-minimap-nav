package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Adds a lazy translated-subtitle track to encyclopedia videos when possible.
 *
 * <p>No subtitle bytes or translation requests are made here. The returned track points at the
 * Atlas Gateway's allowlisted subtitle translation endpoint, so transfer only starts when an
 * installed video backend actually selects that track during playback. Existing native subtitles
 * always win over machine translation.</p>
 */
public final class GeoSubtitleService {
   private GeoSubtitleService() {}

   public static GeoVideo withAutoTranslation(GeoVideo video, String targetLanguage) {
      if (video == null || video.subtitles().isEmpty()) return video;
      String target = normalizeLanguage(targetLanguage);
      if (target.isBlank() || hasLanguage(video.subtitles(), target)) return video;

      String gateway = translationGateway();
      if (gateway.isBlank()) return video;
      GeoVideo.SubtitleTrack source = chooseSource(video, target);
      if (source == null || source.url().isBlank()) return video;

      String sourceLanguage = normalizeLanguage(source.language());
      String translatedUrl = gateway + "/subtitle/translate?url="
         + URLEncoder.encode(source.url(), StandardCharsets.UTF_8)
         + "&source=" + URLEncoder.encode(sourceLanguage.isBlank() ? "auto" : sourceLanguage, StandardCharsets.UTF_8)
         + "&target=" + URLEncoder.encode(target, StandardCharsets.UTF_8);
      GeoVideo.SubtitleTrack translated = new GeoVideo.SubtitleTrack(target, target, translatedUrl, true);
      ArrayList<GeoVideo.SubtitleTrack> tracks = new ArrayList<>(video.subtitles().size() + 1);
      tracks.add(translated);
      tracks.addAll(video.subtitles());
      return new GeoVideo(video.id(), video.title(), video.sourceName(), video.sourceUrl(), video.streamUrl(),
         video.language(), video.durationMillis(), video.thumbnailUrls(), List.copyOf(tracks));
   }

   private static GeoVideo.SubtitleTrack chooseSource(GeoVideo video, String target) {
      String videoLanguage = normalizeLanguage(video.language());
      if (!videoLanguage.isBlank()) {
         for (GeoVideo.SubtitleTrack track : video.subtitles()) {
            if (sameBase(track.language(), videoLanguage)) return track;
         }
      }
      // English tends to be the most widely maintained intermediary track on Commons; it is only
      // preferred when the media's native language is unavailable.
      for (GeoVideo.SubtitleTrack track : video.subtitles()) if (sameBase(track.language(), "en")) return track;
      for (GeoVideo.SubtitleTrack track : video.subtitles()) {
         if (!track.url().isBlank() && !sameBase(track.language(), target)) return track;
      }
      return null;
   }

   private static boolean hasLanguage(List<GeoVideo.SubtitleTrack> tracks, String language) {
      for (GeoVideo.SubtitleTrack track : tracks) {
         if (normalizeLanguage(track.language()).equals(language) || sameBase(track.language(), language)) return true;
      }
      return false;
   }

   private static String translationGateway() {
      LinkedHashSet<String> candidates = new LinkedHashSet<>();
      // An explicitly configured translation Gateway wins. Otherwise reuse the same regional/global
      // Atlas order as knowledge/media so restricted-network users do not need a separate route.
      add(candidates, ClientConfig.configuredTranslationGatewayEndpoint());
      add(candidates, ClientConfig.configuredAtlasRegionalEndpoint());
      add(candidates, ClientConfig.configuredAtlasGlobalEndpoint());
      return candidates.isEmpty() ? "" : candidates.iterator().next();
   }

   private static void add(LinkedHashSet<String> values, String raw) {
      String value = raw == null ? "" : raw.trim();
      while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
      if (!value.isBlank()) values.add(value);
   }

   private static boolean sameBase(String a, String b) { return baseLanguage(a).equals(baseLanguage(b)); }
   private static String normalizeLanguage(String value) {
      return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replace('_', '-');
   }
   private static String baseLanguage(String value) {
      String normalized = normalizeLanguage(value);
      int split = normalized.indexOf('-');
      return split < 0 ? normalized : normalized.substring(0, split);
   }
}
