package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.atlas.AtlasSession;
import com.yucareux.tellusminimap.client.atlas.ClientAtlasState;
import com.yucareux.tellusminimap.client.config.KnowledgePolicy;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

public final class ClientMinimapState {
   private static final int MIN_SIZE = 64;
   private static final int MAX_SIZE = 240;
   private static final int SIZE_STEP = 12;
   private static boolean visible = TellusMinimapSettings.get().enabled();
   private static int width = TellusMinimapSettings.get().width();
   private static int height = TellusMinimapSettings.get().height();
   private static int zoom = TellusMinimapSettings.get().zoom();
   private static float opacity = TellusMinimapSettings.get().opacity();
   private static TellusMinimapSettings.Anchor anchor = TellusMinimapSettings.get().anchor();
   private static TellusMinimapSettings.Theme theme = TellusMinimapSettings.get().theme();
   private static boolean showCompass = TellusMinimapSettings.get().showCompass();
   private static boolean showLocationLabel = TellusMinimapSettings.get().showLocationLabel();
   private static boolean showOtherPlayers = TellusMinimapSettings.get().showOtherPlayers();
   private static boolean geocodingEnabled = TellusMinimapSettings.get().geocodingEnabled();
   private static boolean encyclopediaEnabled = TellusMinimapSettings.get().encyclopediaEnabled();
   private static boolean arrivalPreviewEnabled = TellusMinimapSettings.get().arrivalPreviewEnabled();
   private static boolean reducedMotion = TellusMinimapSettings.get().reducedMotion();
   private static final long PERSIST_DEBOUNCE_NANOS = 400_000_000L;
   private static boolean persistDirty;
   private static long persistAfterNanos;

   static { ClientMapAnimationState.setReducedMotion(reducedMotion); }

   private ClientMinimapState() {}

   public static boolean visible() { return visible; }
   public static void setVisible(boolean value) { if (visible != value) { visible = value; persist(); } }
   public static void toggleVisible() { setVisible(!visible); }
   public static int width() { return Mth.clamp(width, MIN_SIZE, MAX_SIZE); }
   public static int height() { return Mth.clamp(height, MIN_SIZE, MAX_SIZE); }
   public static int zoom() { return Mth.clamp(zoom, 3, 19); }
   public static void setZoom(int value) { int next = Mth.clamp(value, 3, 19); if (zoom != next) { zoom = next; persist(); } }
   public static float opacity() { return Mth.clamp(opacity, 0.5F, 1.0F); }
   public static void cycleOpacity() {
      float next = opacity() >= 0.99F ? 0.65F : opacity() >= 0.84F ? 1.0F : 0.85F;
      if (Math.abs(opacity - next) > 0.001F) { opacity = next; persist(); }
   }
   public static TellusMinimapSettings.Anchor anchor() { return anchor == null ? TellusMinimapSettings.Anchor.TOP_RIGHT : anchor; }
   public static void setAnchor(TellusMinimapSettings.Anchor value) {
      TellusMinimapSettings.Anchor next = value == null ? TellusMinimapSettings.Anchor.TOP_RIGHT : value;
      if (anchor != next) { anchor = next; persist(); }
   }
   public static void cycleAnchor() {
      TellusMinimapSettings.Anchor[] values = TellusMinimapSettings.Anchor.values();
      setAnchor(values[(anchor().ordinal() + 1) % values.length]);
   }
   public static TellusMinimapSettings.Theme theme() { return theme == null ? TellusMinimapSettings.Theme.DARK : theme; }
   public static void setTheme(TellusMinimapSettings.Theme value) {
      TellusMinimapSettings.Theme next = value == null ? TellusMinimapSettings.Theme.DARK : value;
      if (theme != next) { theme = next; persist(); }
   }
   public static void cycleTheme() {
      TellusMinimapSettings.Theme[] values = TellusMinimapSettings.Theme.values();
      setTheme(values[(theme().ordinal() + 1) % values.length]);
   }
   public static boolean showCompass() { return showCompass; }
   public static void toggleCompass() { showCompass = !showCompass; persist(); }
   public static boolean showLocationLabel() { return showLocationLabel; }
   public static void toggleLocationLabel() {
      showLocationLabel = !showLocationLabel;
      if (showLocationLabel) geocodingEnabled = true;
      persist();
   }
   public static boolean showOtherPlayers() { return showOtherPlayers; }
   public static void toggleOtherPlayers() { showOtherPlayers = !showOtherPlayers; persist(); }
   public static boolean geocodingEnabled() { return geocodingEnabled; }
   public static void toggleGeocoding() { geocodingEnabled = !geocodingEnabled; persist(); }
   public static boolean encyclopediaEnabled() { return encyclopediaEnabled; }
   public static void toggleEncyclopedia() {
      encyclopediaEnabled = !encyclopediaEnabled;
      if (!encyclopediaEnabled) AtlasSession.get().clearSession();
      persist();
   }
   /** Compatibility facade; Atlas owns this runtime preference. */
   public static KnowledgePolicy knowledgePolicy() { return ClientAtlasState.knowledgePolicy(); }
   /** Compatibility facade; Atlas owns policy switching and persistence. */
   public static void cycleKnowledgePolicy() { ClientAtlasState.cycleKnowledgePolicy(); }
   /** Compatibility alias for older call sites/source patches. */
   public static void cycleKnowledgeSource() { cycleKnowledgePolicy(); }
   public static String knowledgePolicyTranslationKey() { return ClientAtlasState.knowledgePolicyTranslationKey(); }
   /** Compatibility alias; no longer means domestic/international. */
   public static String knowledgeSourceTranslationKey() { return knowledgePolicyTranslationKey(); }
   public static boolean arrivalPreviewEnabled() { return arrivalPreviewEnabled; }
   public static void toggleArrivalPreview() { arrivalPreviewEnabled = !arrivalPreviewEnabled; persist(); }
   public static boolean reducedMotion() { return reducedMotion; }
   public static void toggleReducedMotion() {
      reducedMotion = !reducedMotion;
      ClientMapAnimationState.setReducedMotion(reducedMotion);
      persist();
   }
   public static void resize(int deltaSteps) { setSize(width + deltaSteps * SIZE_STEP, height + deltaSteps * SIZE_STEP); }
   public static void setSize(int nextWidth, int nextHeight) {
      int clampedWidth = Mth.clamp(nextWidth, MIN_SIZE, MAX_SIZE);
      int clampedHeight = Mth.clamp(nextHeight, MIN_SIZE, MAX_SIZE);
      if (width != clampedWidth || height != clampedHeight) {
         width = clampedWidth;
         height = clampedHeight;
         persist();
      }
   }
   public static String sizeLabel() { return width() + "×" + height(); }
   public static String anchorLabel() { return Component.translatable(anchorTranslationKey()).getString(); }
   public static String anchorTranslationKey() {
      return switch (anchor()) {
         case TOP_LEFT -> "gui.tellus_minimap.map.minimap.anchor.top_left";
         case TOP_RIGHT -> "gui.tellus_minimap.map.minimap.anchor.top_right";
         case BOTTOM_LEFT -> "gui.tellus_minimap.map.minimap.anchor.bottom_left";
         case BOTTOM_RIGHT -> "gui.tellus_minimap.map.minimap.anchor.bottom_right";
      };
   }
   public static String themeTranslationKey() {
      return "gui.tellus_minimap.map.minimap.theme." + theme().name().toLowerCase(java.util.Locale.ROOT);
   }

   private static void persist() {
      persistDirty = true;
      persistAfterNanos = System.nanoTime() + PERSIST_DEBOUNCE_NANOS;
   }

   public static void tickPersistence() {
      if (persistDirty && System.nanoTime() >= persistAfterNanos) flushPersistence();
   }

   public static void flushPersistence() {
      if (!persistDirty) return;
      persistDirty = false;
      TellusMinimapSettings.saveClientState(
         visible, width(), height(), zoom(), anchor(), theme(), opacity(),
         showCompass(), showLocationLabel(), showOtherPlayers(), geocodingEnabled(),
         encyclopediaEnabled(), knowledgePolicy(), arrivalPreviewEnabled(), reducedMotion()
      );
   }
}
