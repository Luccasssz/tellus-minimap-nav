package com.yucareux.tellusminimap.client.widget.map;

import com.mojang.blaze3d.platform.NativeImage;
import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

public class SlippyMapTile {
   private static final AtomicLong NEXT_TEXTURE_ID = new AtomicLong();
   private static final Object UPLOAD_BUDGET_LOCK = new Object();
   private static int uploadsRemaining = 2;
   private static long lastBudgetFrameNanos;
   private static double averageUploadNanos;
   private final SlippyMapTilePos pos;
   private final long textureId = NEXT_TEXTURE_ID.incrementAndGet();
   private long textureRevision;
   private final Object lock = new Object();
   private float transition;
   private NativeImage image;
   private ResourceLocation location;
   private DynamicTexture texture;
   private boolean disposed;
   private long uploadedAtNanos;

   public SlippyMapTile(SlippyMapTilePos pos) {
      this.pos = Objects.requireNonNull(pos, "pos");
   }

   public void update(float partialTicks) {
      synchronized (this.lock) {
         if (this.location != null && this.transition < 1.0F) {
            if (ClientMapAnimationState.reducedMotion()) {
               this.transition = 1.0F;
            } else if (this.uploadedAtNanos != 0L) {
               double elapsedSeconds = Math.max(0.0, (System.nanoTime() - this.uploadedAtNanos) / 1_000_000_000.0);
               this.transition = Mth.clamp((float)(elapsedSeconds / 0.22), 0.0F, 1.0F);
            }
         }
      }
   }

   /**
    * Supplies an image downloaded on a worker thread. If the cache entry was
    * evicted while the download was in flight, ownership is rejected and the
    * image is closed immediately.
    */
   public void supplyImage(NativeImage suppliedImage) {
      NativeImage safeImage = Objects.requireNonNull(suppliedImage, "image");
      synchronized (this.lock) {
         if (this.disposed) {
            safeImage.close();
            return;
         }

         if (this.image != null) {
            this.image.close();
         }

         this.image = safeImage;
      }
   }

   public ResourceLocation getLocation() {
      synchronized (this.lock) {
         if (this.disposed) return null;
         if (this.image != null && takeUploadSlot()) this.uploadImageLocked();
         return this.location;
      }
   }

   /** Reset the render-thread upload budget before drawing one map surface. */
   public static void beginUploadFrame(int budget) {
      synchronized (UPLOAD_BUDGET_LOCK) { uploadsRemaining = Math.max(0, budget); }
   }

   /**
    * Adaptive upload budget: absorb decoded backlog on healthy frames, but collapse to one upload
    * after slow frames or expensive texture submissions. Multiple map surfaces rendered in the
    * same ~4 ms window share one budget rather than resetting it independently.
    */
   public static void beginAdaptiveUploadFrame() {
      synchronized (UPLOAD_BUDGET_LOCK) {
         long now = System.nanoTime();
         long interval = lastBudgetFrameNanos == 0L ? 16_666_667L : now - lastBudgetFrameNanos;
         if (lastBudgetFrameNanos != 0L && interval < 4_000_000L) return;
         lastBudgetFrameNanos = now;
         int budget;
         if (interval > 22_000_000L || averageUploadNanos > 2_500_000.0) budget = 1;
         else if (interval < 14_000_000L && (averageUploadNanos == 0.0 || averageUploadNanos < 900_000.0)) budget = 4;
         else budget = 2;
         uploadsRemaining = budget;
      }
   }

   private static void noteUploadCost(long nanos) {
      synchronized (UPLOAD_BUDGET_LOCK) {
         if (nanos <= 0L) return;
         averageUploadNanos = averageUploadNanos == 0.0 ? nanos : averageUploadNanos * 0.8 + nanos * 0.2;
      }
   }

   private static boolean takeUploadSlot() {
      synchronized (UPLOAD_BUDGET_LOCK) {
         if (uploadsRemaining <= 0) return false;
         uploadsRemaining--;
         return true;
      }
   }

   public float getTransition() {
      synchronized (this.lock) {
         return this.transition;
      }
   }

   public boolean hasDecodedImage() {
      synchronized (this.lock) {
         return !this.disposed && this.image != null;
      }
   }

   public boolean isUploaded() {
      synchronized (this.lock) {
         return !this.disposed && this.location != null;
      }
   }

   public void delete() {
      ResourceLocation releasedLocation;
      DynamicTexture releasedTexture;
      NativeImage releasedImage;
      synchronized (this.lock) {
         if (this.disposed) {
            return;
         }

         this.disposed = true;
         releasedLocation = this.location;
         releasedTexture = this.texture;
         releasedImage = this.image;
         this.location = null;
         this.texture = null;
         this.image = null;
      }

      if (releasedLocation != null) {
         Minecraft.getInstance().getTextureManager().release(releasedLocation);
      } else if (releasedTexture != null) {
         releasedTexture.close();
      }

      if (releasedImage != null) {
         releasedImage.close();
      }
   }

   private void uploadImageLocked() {
      NativeImage pendingImage = Objects.requireNonNull(this.image, "tileImage");
      this.image = null;
      DynamicTexture newTexture = null;
      ResourceLocation oldLocation = this.location;
      DynamicTexture oldTexture = this.texture;

      long uploadStarted = System.nanoTime();
      try {
         newTexture = Objects.requireNonNull(new DynamicTexture(pendingImage), "tileTexture");
         newTexture.upload();
         noteUploadCost(System.nanoTime() - uploadStarted);
         long revision = ++this.textureRevision;
         ResourceLocation id = Objects.requireNonNull(
            TellusMinimap.id("map_" + this.textureId + "_" + revision + "_" + this.pos), "tileId"
         );
         Minecraft.getInstance().getTextureManager().register(id, newTexture);
         // Publish the replacement only after its upload and registration succeeded. The old
         // texture remains drawable up to this point, preventing a stale->fresh blank frame.
         this.location = id;
         this.texture = newTexture;
         this.uploadedAtNanos = System.nanoTime();
         this.transition = ClientMapAnimationState.reducedMotion() ? 1.0F : 0.0F;
      } catch (RuntimeException | Error failure) {
         if (newTexture != null) newTexture.close(); else pendingImage.close();
         throw failure;
      }
      // Cleanup of the superseded texture is deliberately outside the publish transaction: even
      // if an implementation-specific release hook misbehaves, the newly registered texture must
      // remain the live render state rather than being closed by the upload failure handler.
      try {
         if (oldLocation != null) Minecraft.getInstance().getTextureManager().release(oldLocation);
         else if (oldTexture != null) oldTexture.close();
      } catch (RuntimeException ignored) {}
   }

   public boolean isReady() {
      synchronized (this.lock) { return !this.disposed && this.location != null; }
   }

   boolean isDisposed() {
      synchronized (this.lock) {
         return this.disposed;
      }
   }
}
