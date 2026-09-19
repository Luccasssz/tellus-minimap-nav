package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.atlas.GeoMediaSet;
import com.yucareux.tellusminimap.client.atlas.GeoPhoto;
import com.yucareux.tellusminimap.client.atlas.PlacePhotoService;
import com.yucareux.tellusminimap.client.atlas.ui.PhotoCarousel;
import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/** Optional, quiet HUD card: one place name and one licensed/source-aware image. */
final class LocationImageCardRenderer implements AutoCloseable {
   private static final long STABLE_NANOS = 700_000_000L;
   private static final long SHOW_NANOS = 7_500_000_000L;
   private static final long FADE_IN_NANOS = 280_000_000L;
   private static final long FADE_OUT_NANOS = 650_000_000L;
   private static final int CARD_W = 150;
   private static final int CARD_H = 90;
   private static final int TITLE_H = 19;

   private final PhotoCarousel photo = new PhotoCarousel(384, true, false);
   private String placeKey = "";
   private String placeName = "";
   private long changedAtNanos;
   private long shownAtNanos;
   private long generation;
   private CompletableFuture<GeoMediaSet> request;

   void extractRenderState(GuiGraphicsExtractor graphics, MinimapBounds minimap, AddressLabel label, ClientGeoState.GeoPoint point, float overlayAlpha) {
      String next = label != null && label.hasAddress() ? label.minimapText().trim() : "";
      long now = System.nanoTime();
      if (next.isBlank() || point == null) { this.hide(); return; }
      String key = placeIdentityKey(label);
      if (!key.equals(this.placeKey)) {
         this.beginPlace(key, next, now);
      }
      if (this.request == null && this.shownAtNanos == 0L && now - this.changedAtNanos >= STABLE_NANOS) {
         this.startLookup(point.latitude(), point.longitude(), label, key);
      }
      if (this.shownAtNanos == 0L || now - this.shownAtNanos >= SHOW_NANOS) return;

      int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
      int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
      int x = minimap.centerX() >= screenW / 2 ? minimap.x() - CARD_W - 6 : minimap.right() + 6;
      x = Mth.clamp(x, 4, Math.max(4, screenW - CARD_W - 4));
      int y = Mth.clamp(minimap.y(), 4, Math.max(4, screenH - CARD_H - 4));
      float alpha = overlayAlpha * visibility(now);
      if (alpha <= 0.01F) return;

      // If the remote texture has not decoded yet, show nothing rather than a skeleton card that
      // steals attention from the map.
      boolean drawn = this.photo.extractRenderState(graphics, x, y, CARD_W, CARD_H, alpha);
      if (!drawn) return;

      graphics.fill(x, y + CARD_H - TITLE_H, x + CARD_W, y + CARD_H,
         TellusMinimapOverlay.withOpacity(0xD010151B, alpha));
      String title = fit(this.placeName, CARD_W - 10);
      graphics.text(Minecraft.getInstance().font, title, x + 5, y + CARD_H - 14,
         TellusMinimapOverlay.withOpacity(0xFFF6F8FB, alpha), false);
      graphics.outline(x, y, CARD_W, CARD_H, TellusMinimapOverlay.withOpacity(0x667E8C9B, alpha));

      GeoPhoto current = this.photo.currentPhoto();
      if (current != null && !current.sourceName().isBlank()) {
         String credit = fit(current.sourceName(), 54);
         graphics.text(Minecraft.getInstance().font, credit,
            x + CARD_W - Minecraft.getInstance().font.width(credit) - 4, y + 4,
            TellusMinimapOverlay.withOpacity(0xDDE6EBF1, alpha * 0.86F), false);
      }
   }

   private void beginPlace(String key, String name, long now) {
      this.generation++;
      this.placeKey = key;
      this.placeName = name;
      this.changedAtNanos = now;
      this.shownAtNanos = 0L;
      this.request = null;
      this.photo.setPhotos(List.of());
   }

   private void startLookup(double latitude, double longitude, AddressLabel label, String key) {
      long token = ++this.generation;
      // TM52.2: HUD place photos have their own identity/media lane. Encyclopedia failure must not
      // suppress a perfectly valid geographic photo.
      this.request = PlacePhotoService.get().lookup(latitude, longitude, label, this.placeName);
      this.request.whenComplete((media, error) -> Minecraft.getInstance().execute(() -> {
         if (token != this.generation || error != null || media == null || media.photos().isEmpty()) return;
         this.photo.setPhotos(media.photos(), 0);
         this.shownAtNanos = System.nanoTime();
      }));
   }

   private float visibility(long now) {
      if (ClientMapAnimationState.reducedMotion()) return 1.0F;
      long age = Math.max(0L, now - this.shownAtNanos);
      float in = Mth.clamp(age / (float)FADE_IN_NANOS, 0.0F, 1.0F);
      long remaining = SHOW_NANOS - age;
      float out = Mth.clamp(remaining / (float)FADE_OUT_NANOS, 0.0F, 1.0F);
      return Math.min(smoother(in), smoother(out));
   }

   private static String placeIdentityKey(AddressLabel label) {
      if (label == null || !label.hasAddress()) return "";
      return String.join("|",
         normalizeKey(label.country()), normalizeKey(label.level1()), normalizeKey(label.level2()),
         normalizeKey(label.level3()), normalizeKey(label.minimapText()));
   }

   private static String normalizeKey(String value) {
      return value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s._-]+", "");
   }

   private static float smoother(float t) {
      t = Mth.clamp(t, 0.0F, 1.0F);
      return t * t * (3.0F - 2.0F * t);
   }

   private static String fit(String text, int width) {
      if (text == null || text.isBlank()) return "";
      var font = Minecraft.getInstance().font;
      if (font.width(text) <= width) return text;
      String ellipsis = "…";
      return font.plainSubstrByWidth(text, Math.max(1, width - font.width(ellipsis))) + ellipsis;
   }

   void hide() {
      this.generation++;
      this.placeKey = "";
      this.placeName = "";
      this.request = null;
      this.shownAtNanos = 0L;
      this.photo.setPhotos(List.of());
   }

   @Override public void close() {
      this.hide();
      this.photo.close();
   }
}
