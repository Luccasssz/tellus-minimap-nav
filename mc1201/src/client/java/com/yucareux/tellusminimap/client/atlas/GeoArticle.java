package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.geo.AddressLabel;
import java.util.List;
import java.util.Objects;

public record GeoArticle(
   String id,
   String title,
   String description,
   String summary,
   double latitude,
   double longitude,
   double matchDistanceMeters,
   String imageUrl,
   String imageCaption,
   String imageAuthor,
   String imageLicense,
   String sourceName,
   String sourceUrl,
   List<GeoFact> facts
) {
   public GeoArticle {
      id = Objects.requireNonNullElse(id, "");
      title = displayText(title);
      description = displayText(description);
      summary = displayText(summary);
      matchDistanceMeters = Double.isFinite(matchDistanceMeters) && matchDistanceMeters >= 0.0 ? matchDistanceMeters : Double.POSITIVE_INFINITY;
      imageUrl = Objects.requireNonNullElse(imageUrl, "");
      imageCaption = displayText(imageCaption);
      imageAuthor = displayText(imageAuthor);
      imageLicense = Objects.requireNonNullElse(imageLicense, "");
      sourceName = Objects.requireNonNullElse(sourceName, "");
      sourceUrl = Objects.requireNonNullElse(sourceUrl, "");
      facts = List.copyOf(Objects.requireNonNullElse(facts, List.of()));
   }

   private static String displayText(String value) {
      return AddressLabel.normalizePoliticalDisplayText(Objects.requireNonNullElse(value, ""));
   }

   /** True only for explicitly-labelled geographic fallback content, never for a real encyclopedia article. */
   public boolean isPlaceInfo() { return this.id.startsWith("place-info:"); }
   public boolean hasImage() { return !this.imageUrl.isBlank(); }
   public boolean hasSummary() { return !this.summary.isBlank(); }
   public boolean isCloseMatch(double meters) { return Double.isFinite(this.matchDistanceMeters) && this.matchDistanceMeters <= Math.max(0.0, meters); }

      public record GeoFact(String label, String value) {
      public GeoFact {
         label = displayText(label);
         value = displayText(value);
      }
   }
}
