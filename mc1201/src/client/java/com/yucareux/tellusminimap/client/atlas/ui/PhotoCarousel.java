package com.yucareux.tellusminimap.client.atlas.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.yucareux.tellusminimap.client.atlas.GeoPhoto;
import com.yucareux.tellusminimap.client.atlas.RemoteImageTexture;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/**
 * Bounded two-texture photo carousel with deterministic crossfade and failure quarantine.
 *
 * <p>At most the current and next image own a decoder/GPU texture. A broken candidate is attempted
 * once for the lifetime of the current media set, then quarantined so a blocked CDN or malformed
 * image cannot create a retry loop every frame.</p>
 */
public final class PhotoCarousel implements AutoCloseable {
   private static final long HOLD_NANOS = 8_500_000_000L;
   private static final long FADE_NANOS = 650_000_000L;
   private static final long PRELOAD_NANOS = 3_000_000_000L;
   private static final long MANUAL_FADE_NANOS = 240_000_000L;

   private List<GeoPhoto> photos = List.of();
   private boolean[] failed = new boolean[0];
   private int failedCount;
   private int index = -1;
   private int nextIndex = -1;
   private RemoteImageTexture current;
   private RemoteImageTexture next;
   private long shownSinceNanos;
   private boolean closed;
   private boolean manualSwitch;
   private long manualFadeStartNanos;
   private final int targetTextureDimension;
   private final boolean cover;
   private final boolean autoAdvance;

   public PhotoCarousel() { this(640, false, true); }

   public PhotoCarousel(int targetTextureDimension, boolean cover) {
      this(targetTextureDimension, cover, true);
   }

   public PhotoCarousel(int targetTextureDimension, boolean cover, boolean autoAdvance) {
      this.targetTextureDimension = Math.max(128, Math.min(1280, targetTextureDimension));
      this.cover = cover;
      this.autoAdvance = autoAdvance;
   }

   public void setPhotos(List<GeoPhoto> values) { this.setPhotos(values, 0); }

   public void setPhotos(List<GeoPhoto> values, int initialIndex) {
      List<GeoPhoto> safe = values == null ? List.of() : values.stream()
         .filter(Objects::nonNull).filter(GeoPhoto::available).limit(6).toList();
      if (samePhotos(this.photos, safe)) {
         if (!safe.isEmpty() && initialIndex >= 0 && initialIndex < safe.size() && initialIndex != this.index) this.select(initialIndex);
         return;
      }

      GeoPhoto oldPhoto = this.currentPhoto();
      int retainedIndex = findSamePhoto(safe, oldPhoto);
      if (this.current != null && oldPhoto != null && retainedIndex >= 0) {
         // A background media upgrade commonly appends better candidates. Preserve the already
         // decoded current texture when it is still present instead of flashing the pane blank.
         if (this.next != null && this.next != this.current) this.next.close();
         this.next = null;
         this.nextIndex = -1;
         this.manualSwitch = false;
         this.manualFadeStartNanos = 0L;
         this.photos = safe;
         this.failed = new boolean[safe.size()];
         this.failedCount = 0;
         this.index = retainedIndex;
         this.shownSinceNanos = System.nanoTime();
         return;
      }

      this.releaseTextures();
      this.photos = safe;
      this.failed = new boolean[safe.size()];
      this.failedCount = 0;
      this.index = safe.isEmpty() ? -1 : Mth.clamp(initialIndex, 0, safe.size() - 1);
      this.nextIndex = -1;
      this.shownSinceNanos = System.nanoTime();
      if (!safe.isEmpty()) this.current = new RemoteImageTexture(safe.get(this.index).urls(), this.targetTextureDimension);
   }

   public boolean hasPhotos() { return !this.photos.isEmpty(); }
   public boolean allFailed() { return !this.photos.isEmpty() && this.failedCount >= this.photos.size(); }
   public GeoPhoto currentPhoto() {
      return this.index >= 0 && this.index < this.photos.size() && !this.failed[this.index] ? this.photos.get(this.index) : null;
   }
   public int currentIndex() { return this.index; }
   public int photoCount() { return this.photos.size(); }

   public boolean next() { return this.step(1); }
   public boolean previous() { return this.step(-1); }

   public boolean select(int requestedIndex) {
      if (this.closed || this.photos.isEmpty()) return false;
      int candidate = Math.floorMod(requestedIndex, this.photos.size());
      if (candidate >= this.failed.length || this.failed[candidate]) return false;
      return this.switchTo(candidate);
   }

   private boolean step(int direction) {
      if (this.closed || this.photos.isEmpty() || this.failedCount >= this.photos.size()) return false;
      int size = this.photos.size();
      int start = this.index < 0 ? 0 : this.index;
      for (int offset = 1; offset <= size; offset++) {
         int candidate = Math.floorMod(start + direction * offset, size);
         if (!this.failed[candidate]) return this.switchTo(candidate);
      }
      return false;
   }

   private boolean switchTo(int candidate) {
      if (candidate < 0 || candidate >= this.photos.size() || candidate == this.index) return false;
      if (this.current == null) {
         this.index = candidate;
         this.current = new RemoteImageTexture(this.photos.get(candidate).urls(), this.targetTextureDimension);
         this.shownSinceNanos = System.nanoTime();
         return true;
      }
      // Keep the current texture visible while the requested image decodes. Once the new texture is
      // ready, cross-fade between the two instead of blanking the image pane for a few frames.
      if (this.next != null) this.next.close();
      this.nextIndex = candidate;
      this.next = new RemoteImageTexture(this.photos.get(candidate).urls(), this.targetTextureDimension);
      this.manualSwitch = true;
      this.manualFadeStartNanos = 0L;
      return true;
   }

   /** Returns true if at least one image texture was drawn. */
   public boolean render(GuiGraphics graphics, int x, int y, int width, int height, float alpha) {
      if (this.closed || this.photos.isEmpty() || width <= 0 || height <= 0) return false;
      long now = System.nanoTime();
      this.recoverFailures(now);
      if (this.allFailed()) return false;
      this.ensureCurrent(now);
      if (this.current == null) return false;

      if (this.current.failed()) {
         this.markFailed(this.index);
         this.current.close();
         this.current = null;
         this.recoverFailures(now);
         this.ensureCurrent(now);
         if (this.current == null) return false;
      }

      if (this.manualSwitch && this.next != null) {
         if (this.next.failed()) {
            this.markFailed(this.nextIndex);
            this.next.close();
            this.next = null;
            this.nextIndex = -1;
            this.manualSwitch = false;
            this.manualFadeStartNanos = 0L;
         } else {
            ResourceLocation nextReady = this.next.location();
            ResourceLocation currentReady = this.current.location();
            if (nextReady != null) {
               if (this.manualFadeStartNanos == 0L) this.manualFadeStartNanos = now;
               float fade = ClientMapAnimationState.reducedMotion() ? 1.0F
                  : Mth.clamp((now - this.manualFadeStartNanos) / (float)MANUAL_FADE_NANOS, 0.0F, 1.0F);
               float eased = fade * fade * (3.0F - 2.0F * fade);
               boolean drawn = false;
               if (currentReady != null && eased < 0.999F) {
                  this.blitFit(graphics, this.current, currentReady, x, y, width, height, alpha * (1.0F - eased));
                  drawn = true;
               }
               this.blitFit(graphics, this.next, nextReady, x, y, width, height, alpha * eased);
               drawn = true;
               if (fade >= 0.999F) this.finishAdvance(now);
               return drawn;
            }
         }
      }

      long elapsed = Math.max(0L, now - this.shownSinceNanos);
      boolean reducedMotion = ClientMapAnimationState.reducedMotion();
      if (this.autoAdvance && !reducedMotion && this.photos.size() - this.failedCount > 1 && elapsed >= PRELOAD_NANOS) this.ensureNext();
      if (this.next != null && this.next.failed()) {
         this.markFailed(this.nextIndex);
         this.next.close();
         this.next = null;
         this.nextIndex = -1;
         this.ensureNext();
      }

      ResourceLocation currentLocation = this.current.location();
      ResourceLocation nextLocation = null;
      float fade = 0.0F;
      if (this.autoAdvance && !reducedMotion && elapsed >= HOLD_NANOS && this.next != null) {
         nextLocation = this.next.location();
         if (nextLocation != null) fade = Mth.clamp((elapsed - HOLD_NANOS) / (float)FADE_NANOS, 0.0F, 1.0F);
      }

      boolean drawn = false;
      if (currentLocation != null && 1.0F - fade > 0.001F) {
         this.blitFit(graphics, this.current, currentLocation, x, y, width, height, alpha * (1.0F - fade));
         drawn = true;
      }
      if (nextLocation != null && fade > 0.001F) {
         this.blitFit(graphics, this.next, nextLocation, x, y, width, height, alpha * fade);
         drawn = true;
      }
      if (fade >= 0.999F && this.next != null && this.nextIndex >= 0) this.finishAdvance(now);
      return drawn;
   }

   private void recoverFailures(long now) {
      if (this.current != null && this.current.failed()) {
         this.markFailed(this.index);
         this.current.close();
         this.current = null;
      }
      if (this.next != null && this.next.failed()) {
         this.markFailed(this.nextIndex);
         this.next.close();
         this.next = null;
         this.nextIndex = -1;
      }
      if (this.current == null && !this.allFailed()) {
         int candidate = this.findNextUsable(this.index < 0 ? -1 : this.index - 1);
         if (candidate >= 0) {
            this.index = candidate;
            this.current = new RemoteImageTexture(this.photos.get(candidate).urls(), this.targetTextureDimension);
            this.shownSinceNanos = now;
         }
      }
   }

   private void ensureCurrent(long now) {
      if (this.current != null || this.allFailed()) return;
      int candidate = this.index >= 0 && this.index < this.photos.size() && !this.failed[this.index]
         ? this.index : this.findNextUsable(this.index);
      if (candidate < 0) return;
      this.index = candidate;
      this.current = new RemoteImageTexture(this.photos.get(candidate).urls(), this.targetTextureDimension);
      this.shownSinceNanos = now;
   }

   private void ensureNext() {
      if (this.next != null || this.current == null || this.allFailed()) return;
      int candidate = this.findNextUsable(this.index);
      if (candidate < 0 || candidate == this.index) return;
      this.nextIndex = candidate;
      this.next = new RemoteImageTexture(this.photos.get(candidate).urls(), this.targetTextureDimension);
   }

   private int findNextUsable(int afterIndex) {
      int size = this.photos.size();
      if (size == 0 || this.failedCount >= size) return -1;
      int base = Math.floorMod(afterIndex, size);
      for (int offset = 1; offset <= size; offset++) {
         int candidate = (base + offset) % size;
         if (!this.failed[candidate]) return candidate;
      }
      return -1;
   }

   private void markFailed(int candidate) {
      if (candidate < 0 || candidate >= this.failed.length || this.failed[candidate]) return;
      this.failed[candidate] = true;
      this.failedCount++;
   }

   private void finishAdvance(long now) {
      if (this.next == null || this.nextIndex < 0) return;
      if (this.current != null) this.current.close();
      this.current = this.next;
      this.index = this.nextIndex;
      this.next = null;
      this.nextIndex = -1;
      this.manualSwitch = false;
      this.manualFadeStartNanos = 0L;
      this.shownSinceNanos = now;
   }

   private void blitFit(GuiGraphics graphics, RemoteImageTexture texture, ResourceLocation location,
      int x, int y, int width, int height, float alpha) {
      int sw = Math.max(1, texture.width()), sh = Math.max(1, texture.height());
      float fit = this.cover ? Math.max(width / (float)sw, height / (float)sh) : Math.min(width / (float)sw, height / (float)sh);
      int dw = Math.max(1, Math.round(sw * fit)), dh = Math.max(1, Math.round(sh * fit));
      int dx = x + (width - dw) / 2, dy = y + (height - dh) / 2;
      RenderSystem.enableBlend(); RenderSystem.defaultBlendFunc();
      RenderSystem.setShaderColor(1F, 1F, 1F, Mth.clamp(alpha, 0F, 1F));
      if (this.cover) graphics.enableScissor(x, y, x + width, y + height);
      try { graphics.blit(location, dx, dy, dw, dh, 0.0F, 0.0F, sw, sh, sw, sh); }
      finally {
         if (this.cover) graphics.disableScissor();
         RenderSystem.setShaderColor(1F, 1F, 1F, 1F); RenderSystem.disableBlend();
      }
   }

   private static int findSamePhoto(List<GeoPhoto> photos, GeoPhoto target) {
      if (target == null || photos == null) return -1;
      for (int i = 0; i < photos.size(); i++) {
         GeoPhoto candidate = photos.get(i);
         if (Objects.equals(candidate.id(), target.id()) && Objects.equals(candidate.urls(), target.urls())) return i;
      }
      return -1;
   }

   private static boolean samePhotos(List<GeoPhoto> a, List<GeoPhoto> b) {
      if (a.size() != b.size()) return false;
      for (int i = 0; i < a.size(); i++) {
         if (!Objects.equals(a.get(i).id(), b.get(i).id()) || !Objects.equals(a.get(i).urls(), b.get(i).urls())) return false;
      }
      return true;
   }

   private void releaseTextures() {
      if (this.current != null) this.current.close();
      if (this.next != null && this.next != this.current) this.next.close();
      this.current = null;
      this.next = null;
      this.nextIndex = -1;
      this.manualSwitch = false;
      this.manualFadeStartNanos = 0L;
   }

   @Override public void close() {
      if (this.closed) return;
      this.closed = true;
      this.releaseTextures();
      this.photos = List.of();
      this.failed = new boolean[0];
      this.failedCount = 0;
      this.index = -1;
   }
}
