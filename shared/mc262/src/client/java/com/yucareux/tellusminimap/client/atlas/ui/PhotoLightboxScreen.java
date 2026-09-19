package com.yucareux.tellusminimap.client.atlas.ui;

import com.yucareux.tellusminimap.client.atlas.GeoPhoto;
import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * In-game photo viewer used by the geographic encyclopedia.
 *
 * <p>The viewer deliberately stays inside Minecraft: it does not open a browser, keeps at most one
 * full-size remote texture alive, and exposes keyboard/mouse navigation. Captions and attribution
 * remain visible so image provenance is not lost when the image is enlarged.</p>
 */
public final class PhotoLightboxScreen extends Screen {
   private final Screen parent;
   private final List<GeoPhoto> photos;
   private final PhotoCarousel carousel = new PhotoCarousel(1280, false, false);
   private final int initialIndex;

   private int imageX;
   private int imageY;
   private int imageW;
   private int imageH;
   private int closeX;
   private int closeY;

   public PhotoLightboxScreen(Screen parent, List<GeoPhoto> photos, int initialIndex) {
      super(Component.translatable("gui.tellus_minimap.encyclopedia.photo_viewer"));
      this.parent = parent;
      this.photos = photos == null ? List.of() : photos.stream().filter(p -> p != null && p.available()).limit(6).toList();
      this.initialIndex = Math.max(0, Math.min(Math.max(0, this.photos.size() - 1), initialIndex));
   }

   @Override
   protected void init() {
      this.carousel.setPhotos(this.photos, this.initialIndex);
   }

   @Override
   public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.extractBackground(this, graphics, mouseX, mouseY, delta);
      graphics.fill(0, 0, this.width, this.height, 0xE6080B0F);

      int marginX = Math.max(18, Math.min(54, this.width / 18));
      int top = Math.max(28, this.height / 18);
      int footer = Math.max(58, Math.min(92, this.height / 5));
      this.imageX = marginX;
      this.imageY = top;
      this.imageW = Math.max(64, this.width - marginX * 2);
      this.imageH = Math.max(64, this.height - top - footer);

      graphics.fill(this.imageX - 1, this.imageY - 1, this.imageX + this.imageW + 1, this.imageY + this.imageH + 1, 0xFF1A2028);
      boolean drawn = this.carousel.extractRenderState(graphics, this.imageX, this.imageY, this.imageW, this.imageH, 1.0F);
      if (!drawn) {
         Component state = this.carousel.allFailed()
            ? Component.translatable("gui.tellus_minimap.encyclopedia.photo_unavailable")
            : Component.translatable("gui.tellus_minimap.encyclopedia.photo_loading");
         graphics.centeredText(this.font, state, this.width / 2, this.imageY + this.imageH / 2 - 4, TellusUi.SECONDARY);
      }

      this.closeX = this.width - marginX - 24;
      this.closeY = Math.max(8, top - 26);
      boolean closeHover = mouseX >= this.closeX && mouseX < this.closeX + 24 && mouseY >= this.closeY && mouseY < this.closeY + 24;
      if (closeHover) graphics.fill(this.closeX, this.closeY, this.closeX + 24, this.closeY + 24, 0x664A5664);
      TellusIcons.draw(graphics, TellusIcons.Glyph.CLOSE, this.closeX + 4, this.closeY + 4, 16, closeHover ? TellusUi.TEXT : TellusUi.SECONDARY);

      if (this.carousel.photoCount() > 1) {
         int centerY = this.imageY + this.imageH / 2 - 18;
         this.renderArrow(graphics, this.imageX + 8, centerY, false, mouseX, mouseY);
         this.renderArrow(graphics, this.imageX + this.imageW - 44, centerY, true, mouseX, mouseY);
      }

      GeoPhoto photo = this.carousel.currentPhoto();
      int textY = this.imageY + this.imageH + 10;
      if (photo != null && !photo.caption().isBlank()) {
         String caption = this.font.plainSubstrByWidth(photo.caption(), Math.max(40, this.imageW - 120));
         graphics.text(this.font, caption, this.imageX, textY, TellusUi.TEXT, false);
      }
      String count = this.carousel.photoCount() <= 0 ? "" : (Math.max(0, this.carousel.currentIndex()) + 1) + " / " + this.carousel.photoCount();
      if (!count.isBlank()) graphics.text(this.font, count, this.imageX + this.imageW - this.font.width(count), textY, TellusUi.SECONDARY, false);

      String credit = photoCredit(photo);
      if (!credit.isBlank()) {
         String clipped = this.font.plainSubstrByWidth(credit, Math.max(40, this.imageW));
         graphics.text(this.font, clipped, this.imageX, textY + 13, TellusUi.MUTED, false);
      }
      graphics.text(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.photo_controls"), this.imageX, textY + 27, TellusUi.MUTED, false);
      super.extractRenderState(graphics, mouseX, mouseY, delta);
   }

   private void renderArrow(GuiGraphicsExtractor graphics, int x, int y, boolean next, int mouseX, int mouseY) {
      boolean hovered = mouseX >= x && mouseX < x + 36 && mouseY >= y && mouseY < y + 36;
      graphics.fill(x, y, x + 36, y + 36, hovered ? 0xB83A4654 : 0x88303A46);
      TellusIcons.draw(graphics, next ? TellusIcons.Glyph.CHEVRON_RIGHT : TellusIcons.Glyph.CHEVRON_LEFT,
         x + 10, y + 10, 16, hovered ? TellusUi.TEXT : TellusUi.SECONDARY);
   }

   @Override
   public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) { double mouseX = event.x(), mouseY = event.y(); int button = event.button();
      if (button == 0) {
         if (mouseX >= this.closeX && mouseX < this.closeX + 24 && mouseY >= this.closeY && mouseY < this.closeY + 24) {
            this.onClose();
            return true;
         }
         if (this.carousel.photoCount() > 1) {
            int arrowY = this.imageY + this.imageH / 2 - 18;
            if (mouseX >= this.imageX + 8 && mouseX < this.imageX + 44 && mouseY >= arrowY && mouseY < arrowY + 36) {
               this.carousel.previous();
               return true;
            }
            if (mouseX >= this.imageX + this.imageW - 44 && mouseX < this.imageX + this.imageW - 8 && mouseY >= arrowY && mouseY < arrowY + 36) {
               this.carousel.next();
               return true;
            }
         }
      }
      return super.mouseClicked(event, doubleClick);
   }

   @Override
   public boolean keyPressed(net.minecraft.client.input.KeyEvent event) { int keyCode = event.key(), scanCode = event.scancode(), modifiers = event.modifiers();
      if (keyCode == GLFW.GLFW_KEY_LEFT) { this.carousel.previous(); return true; }
      if (keyCode == GLFW.GLFW_KEY_RIGHT) { this.carousel.next(); return true; }
      return super.keyPressed(event);
   }

   @Override
   public void removed() {
      this.carousel.close();
      super.removed();
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.gui.setScreen(this.parent);
   }

   private static String photoCredit(GeoPhoto photo) {
      if (photo == null) return "";
      java.util.LinkedHashSet<String> parts = new java.util.LinkedHashSet<>();
      if (!photo.sourceName().isBlank()) parts.add(photo.sourceName());
      if (!photo.author().isBlank()) parts.add(photo.author());
      if (!photo.license().isBlank()) parts.add(photo.license());
      return String.join(" · ", parts);
   }
}
