package com.yucareux.tellusminimap.client.atlas;

import java.util.List;
import java.util.Objects;

public record GeoMediaSet(List<GeoPhoto> photos, List<GeoVideo> videos) {
   public static final GeoMediaSet EMPTY = new GeoMediaSet(List.of(), List.of());

   public GeoMediaSet {
      photos = List.copyOf(Objects.requireNonNullElse(photos, List.of()));
      videos = List.copyOf(Objects.requireNonNullElse(videos, List.of()));
   }
}
