package com.yucareux.tellusminimap.client.config;

/** User-intent policy for encyclopedia/knowledge provider selection. */
public enum KnowledgePolicy {
   SMART,
   LANGUAGE_FIRST,
   OPEN_DATA_FIRST,
   LOW_LATENCY;

   public KnowledgePolicy next() {
      KnowledgePolicy[] values = values();
      return values[(this.ordinal() + 1) % values.length];
   }
}
