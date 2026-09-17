package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Conservative recommendation filter for optional encyclopedia media.
 *
 * <p>This is intentionally scoped to video/media recommendations; it never rewrites factual place
 * names or encyclopedia prose. It is a best-effort topic guard, not a guarantee that third-party
 * pages are free of sensitive material.</p>
 */
final class MediaContentSafety {
   private static final Set<String> NEUTRAL_BLOCK = Set.of(
      "politics", "political", "election", "campaign", "government", "parliament", "president", "prime minister",
      "protest", "riot", "war", "military", "armed conflict", "sanction", "geopolitic", "terrorism",
      "政治", "政党", "选举", "選舉", "政府", "议会", "議會", "总统", "總統", "总理", "總理",
      "抗议", "抗議", "示威", "战争", "戰爭", "军事", "軍事", "冲突", "衝突", "制裁", "恐怖主义", "恐怖主義"
   );

   private MediaContentSafety() {}

   static boolean neutralTopic(GeoArticle article) {
      if (!ClientConfig.neutralMediaFilterEnabled()) return true;
      if (article == null) return true;
      return neutralText(article.title() + " " + article.description() + " " + article.summary());
   }

   static GeoMediaSet filterVideos(GeoMediaSet input, GeoArticle article) {
      if (input == null || input.videos().isEmpty() || !ClientConfig.neutralMediaFilterEnabled()) return input == null ? GeoMediaSet.EMPTY : input;
      if (!neutralTopic(article)) return new GeoMediaSet(input.photos(), List.of());
      List<GeoVideo> safe = new ArrayList<>();
      for (GeoVideo video : input.videos()) {
         if (video != null && neutralText(video.title() + " " + video.sourceName())) safe.add(video);
      }
      return new GeoMediaSet(input.photos(), safe);
   }

   private static boolean neutralText(String text) {
      String value = text == null ? "" : text.toLowerCase(Locale.ROOT);
      for (String blocked : NEUTRAL_BLOCK) if (value.contains(blocked)) return false;
      return true;
   }
}
