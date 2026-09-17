package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.config.KnowledgePolicy;
import java.util.Locale;

/** Client-side Atlas preferences with their own persistence lifecycle. */
public final class ClientAtlasState {
   private static final long PERSIST_DEBOUNCE_NANOS = 400_000_000L;
   private static KnowledgePolicy knowledgePolicy = ClientConfig.configuredKnowledgePolicy();
   private static GeoAdminLevel adminLevel = GeoAdminLevel.ADMIN3;
   private static boolean persistDirty;
   private static long persistAfterNanos;

   private ClientAtlasState() {}

   public static KnowledgePolicy knowledgePolicy() {
      return knowledgePolicy == null ? KnowledgePolicy.SMART : knowledgePolicy;
   }

   public static void cycleKnowledgePolicy() {
      KnowledgePolicy[] values = KnowledgePolicy.values();
      setKnowledgePolicy(values[(knowledgePolicy().ordinal() + 1) % values.length]);
   }

   static void setKnowledgePolicy(KnowledgePolicy value) {
      KnowledgePolicy next = value == null ? KnowledgePolicy.SMART : value;
      if (knowledgePolicy != next) {
         knowledgePolicy = next;
         persistDirty = true;
         persistAfterNanos = System.nanoTime() + PERSIST_DEBOUNCE_NANOS;
      }
   }


   /** Shared by the compact card and full encyclopedia. Defaults to county/district scope. */
   public static GeoAdminLevel adminLevel() { return adminLevel == null ? GeoAdminLevel.ADMIN3 : adminLevel; }

   public static void setAdminLevel(GeoAdminLevel value) { adminLevel = value == null ? GeoAdminLevel.ADMIN3 : value; }

   public static boolean useBroaderAdminLevel() {
      GeoAdminLevel current = adminLevel();
      GeoAdminLevel next = current.broader();
      if (next == current) return false;
      adminLevel = next;
      return true;
   }

   public static boolean useFinerAdminLevel() {
      GeoAdminLevel current = adminLevel();
      GeoAdminLevel next = current.finer();
      if (next == current) return false;
      adminLevel = next;
      return true;
   }

   public static String adminLevelTranslationKey() { return adminLevel().translationKey(); }

   public static String knowledgePolicyTranslationKey() {
      return "gui.tellus_minimap.encyclopedia.source_policy." + knowledgePolicy().name().toLowerCase(Locale.ROOT);
   }

   public static void tickPersistence() {
      if (persistDirty && System.nanoTime() >= persistAfterNanos) flushPersistence();
   }

   public static void flushPersistence() {
      if (!persistDirty) return;
      persistDirty = false;
      ClientConfig.saveKnowledgePolicy(knowledgePolicy());
   }
}
