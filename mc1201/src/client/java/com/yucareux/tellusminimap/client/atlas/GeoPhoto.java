package com.yucareux.tellusminimap.client.atlas;

import java.util.List;
import java.util.Objects;

/** One geographically validated photograph candidate for a place. */
public record GeoPhoto(
   String id,
   String caption,
   String author,
   String license,
   String sourceName,
   String sourceUrl,
   double latitude,
   double longitude,
   double distanceMeters,
   double confidence,
   List<String> urls
) {
   public GeoPhoto {
      id = Objects.requireNonNullElse(id, "");
      caption = Objects.requireNonNullElse(caption, "");
      author = Objects.requireNonNullElse(author, "");
      license = Objects.requireNonNullElse(license, "");
      sourceName = Objects.requireNonNullElse(sourceName, "");
      sourceUrl = Objects.requireNonNullElse(sourceUrl, "");
      distanceMeters = Double.isFinite(distanceMeters) && distanceMeters >= 0.0 ? distanceMeters : Double.POSITIVE_INFINITY;
      confidence = Double.isFinite(confidence) ? Math.max(0.0, Math.min(1.0, confidence)) : 0.0;
      urls = List.copyOf(Objects.requireNonNullElse(urls, List.of()));
   }

   public boolean available() { return !this.urls.isEmpty(); }
}
