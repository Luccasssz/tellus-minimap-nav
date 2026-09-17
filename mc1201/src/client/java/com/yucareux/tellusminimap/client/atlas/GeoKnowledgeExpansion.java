package com.yucareux.tellusminimap.client.atlas;

import java.util.List;
import java.util.Objects;

public record GeoKnowledgeExpansion(List<GeoSection> sections) {
   public static final GeoKnowledgeExpansion EMPTY = new GeoKnowledgeExpansion(List.of());
   public GeoKnowledgeExpansion { sections = List.copyOf(Objects.requireNonNullElse(sections, List.of())); }
}
