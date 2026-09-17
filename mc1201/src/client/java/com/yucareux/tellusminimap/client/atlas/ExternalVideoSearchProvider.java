package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.map.CoordinateAdapters;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Generates an external search link without scraping or reproducing third-party video content. */
final class ExternalVideoSearchProvider implements GeoMediaProvider {
   @Override
   public CompletableFuture<GeoMediaSet> find(double latitude, double longitude, String language, GeoArticle article, boolean includeVideo) {
      if (!includeVideo || article == null || article.title().isBlank() || !MediaContentSafety.neutralTopic(article)) {
         return CompletableFuture.completedFuture(GeoMediaSet.EMPTY);
      }
      String query = URLEncoder.encode(article.title() + " 旅行 地理", StandardCharsets.UTF_8);
      boolean mainland = CoordinateAdapters.isInsideChina(latitude, longitude);
      String source = mainland ? "哔哩哔哩 / Bilibili" : "YouTube";
      String url = mainland ? "https://search.bilibili.com/all?keyword=" + query
         : "https://www.youtube.com/results?search_query=" + query;
      String title = mainland ? "在哔哩哔哩搜索相关视频" : "Search related videos on YouTube";
      GeoVideo link = new GeoVideo("external-search:" + (mainland ? "bilibili:" : "youtube:") + article.id(),
         title, source, url, "", language, 0L, List.of(), List.of());
      return CompletableFuture.completedFuture(new GeoMediaSet(List.of(), List.of(link)));
   }
}
