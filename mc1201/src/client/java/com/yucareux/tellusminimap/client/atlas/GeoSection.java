package com.yucareux.tellusminimap.client.atlas;

import java.util.Objects;

public record GeoSection(
   String title,
   String text,
   String sourceName,
   String sourceUrl,
   String sourceLanguage,
   String license,
   boolean translated
) {
   public GeoSection {
      title = Objects.requireNonNullElse(title, "").trim();
      text = Objects.requireNonNullElse(text, "").trim();
      sourceName = Objects.requireNonNullElse(sourceName, "").trim();
      sourceUrl = Objects.requireNonNullElse(sourceUrl, "").trim();
      sourceLanguage = Objects.requireNonNullElse(sourceLanguage, "").trim();
      license = Objects.requireNonNullElse(license, "").trim();
   }
}
