package com.yucareux.tellusminimap.client.ui;

import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Tellus-native button with restrained hierarchy and frame-rate independent hover motion. */
public class TellusButton extends Button {
   public enum Style { PRIMARY, SURFACE, GHOST, ICON, DANGER }

   private final Style style;
   private final TellusIcons.Glyph glyph;
   private float hover;
   private long lastFrameNanos;
   private long pressedAtNanos;
   private Component tooltip;
   private long hoverSinceNanos;

   public TellusButton(int x, int y, int width, int height, Component message, OnPress onPress, Style style) {
      this(x, y, width, height, message, onPress, style, null);
   }

   public TellusButton(int x, int y, int width, int height, Component message, OnPress onPress, Style style, TellusIcons.Glyph glyph) {
      super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
      this.style = style == null ? Style.SURFACE : style;
      this.glyph = glyph;
   }

   public static TellusButton primary(int x, int y, int width, int height, Component message, OnPress onPress) {
      return new TellusButton(x, y, width, height, message, onPress, Style.PRIMARY);
   }

   public static TellusButton surface(int x, int y, int width, int height, Component message, OnPress onPress) {
      return new TellusButton(x, y, width, height, message, onPress, Style.SURFACE);
   }

   public static TellusButton ghost(int x, int y, int width, int height, Component message, OnPress onPress) {
      return new TellusButton(x, y, width, height, message, onPress, Style.GHOST);
   }

   public static TellusButton icon(int x, int y, int size, TellusIcons.Glyph glyph, Component narration, OnPress onPress) {
      return new TellusButton(x, y, size, size, narration, onPress, Style.ICON, glyph);
   }

   /** Plain-language help for settings/actions that are not self-explanatory. */
   public TellusButton withTooltip(Component tooltip) {
      this.tooltip = tooltip;
      return this;
   }

   @Override
   public void onPress(net.minecraft.client.input.InputWithModifiers event) {
      this.pressedAtNanos = System.nanoTime();
      super.onPress(event);
   }

   @Override
   protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
      boolean hoveredNow = this.active && this.isMouseOver(mouseX, mouseY);
      boolean hot = this.active && this.isHoveredOrFocused();
      long nowNanos = System.nanoTime();
      if (hoveredNow) { if (this.hoverSinceNanos == 0L) this.hoverSinceNanos = nowNanos; }
      else this.hoverSinceNanos = 0L;
      float target = hot ? 1.0F : 0.0F;
      if (ClientMapAnimationState.reducedMotion()) this.hover = target;
      else this.hover = TellusMotion.chase(this.hover, target, TellusMotion.HOVER_SPEED, this.frameSeconds());

      int x = this.getX();
      int y = this.getY();
      int width = this.getWidth();
      int height = this.getHeight();
      float opacity = this.active ? 1.0F : 0.52F;

      int fill = switch (this.style) {
         case PRIMARY -> blend(TellusUi.ACCENT_SURFACE, 0xFF31557A, this.hover);
         case SURFACE -> blend(TellusUi.SURFACE, TellusUi.SURFACE_HOVER, this.hover);
         case GHOST -> TellusUi.alpha(TellusUi.SURFACE_HOVER, this.hover * 0.82F);
         case ICON -> TellusUi.alpha(TellusUi.OVERLAY, 0.68F + this.hover * 0.18F);
         case DANGER -> blend(0xFF4B2929, 0xFF613332, this.hover);
      };

      if (this.style == Style.ICON) {
         TellusUi.elevatedCard(graphics, x, y, width, height, fill, opacity);
      } else if (this.style == Style.GHOST) {
         if (this.hover > 0.02F) TellusUi.roundedRect(graphics, x, y, width, height, TellusMetrics.CORNER_SMALL, TellusUi.alpha(fill, opacity));
      } else {
         TellusUi.roundedRect(graphics, x, y, width, height, TellusMetrics.CORNER_SMALL, TellusUi.alpha(fill, opacity));
         graphics.fill(x + 2, y, x + width - 2, y + 1, TellusUi.alpha(0x15FFFFFF, opacity));
      }

      int textColor = this.active
         ? (this.style == Style.PRIMARY ? 0xFFF4F8FF : TellusUi.TEXT)
         : TellusUi.MUTED;
      if (this.glyph != null) {
         // Give icon-only actions feedback inside the glyph itself, not just on the card. Hover
         // brightens/grows the symbol subtly; a click produces a short compress/rebound pulse.
         long age = this.pressedAtNanos == 0L ? Long.MAX_VALUE : System.nanoTime() - this.pressedAtNanos;
         float press = age >= 160_000_000L ? 0.0F : 1.0F - age / 160_000_000.0F;
         int glyphSize = Mth.clamp(Math.round(12.0F + this.hover * 1.4F - press * 1.1F), 10, 14);
         int glyphColor = blend(textColor, TellusUi.ACCENT, Mth.clamp(this.hover * 0.68F + press * 0.22F, 0.0F, 0.82F));
         if (this.hover > 0.02F || press > 0.02F) {
            int halo = Math.min(width - 6, height - 6);
            int hx = x + (width - halo) / 2;
            int hy = y + (height - halo) / 2;
            TellusUi.roundedRect(graphics, hx, hy, halo, halo, Math.max(2, halo / 4),
               TellusUi.alpha(TellusUi.ACCENT_SOFT, Math.min(0.40F, this.hover * 0.24F + press * 0.12F)));
         }
         int gx = x + (width - glyphSize) / 2;
         int gy = y + (height - glyphSize) / 2 - (this.hover > 0.65F && press <= 0.01F ? 1 : 0);
         TellusIcons.draw(graphics, this.glyph, gx, gy, glyphSize, TellusUi.alpha(glyphColor, opacity));
      } else {
         String text = this.getMessage().getString();
         int max = Math.max(4, width - 12);
         if (Minecraft.getInstance().font.width(text) > max) {
            String ellipsis = "…";
            text = Minecraft.getInstance().font.plainSubstrByWidth(text, Math.max(1, max - Minecraft.getInstance().font.width(ellipsis))) + ellipsis;
         }
         int textX = x + (width - Minecraft.getInstance().font.width(text)) / 2;
         int textY = y + (height - 8) / 2;
         graphics.text(Minecraft.getInstance().font, text, textX, textY, TellusUi.alpha(textColor, opacity), false);
      }

      if (this.isFocused()) TellusUi.focusRing(graphics, x, y, width, height, 0.72F);
      if (this.tooltip != null && (this.isFocused() || (hoveredNow && nowNanos - this.hoverSinceNanos >= 320_000_000L))) {
         graphics.setTooltipForNextFrame(Minecraft.getInstance().font, this.tooltip, mouseX, mouseY);
      }
   }

   private float frameSeconds() {
      long now = System.nanoTime();
      float dt = this.lastFrameNanos == 0L ? 1.0F / 60.0F : (float)((now - this.lastFrameNanos) / 1_000_000_000.0);
      this.lastFrameNanos = now;
      return Mth.clamp(dt, 1.0F / 240.0F, 0.10F);
   }

   private static int blend(int a, int b, float amount) {
      float t = Mth.clamp(amount, 0.0F, 1.0F);
      int aa = (a >>> 24) & 255, ar = (a >>> 16) & 255, ag = (a >>> 8) & 255, ab = a & 255;
      int ba = (b >>> 24) & 255, br = (b >>> 16) & 255, bg = (b >>> 8) & 255, bb = b & 255;
      int oa = Math.round(aa + (ba - aa) * t);
      int or = Math.round(ar + (br - ar) * t);
      int og = Math.round(ag + (bg - ag) * t);
      int ob = Math.round(ab + (bb - ab) * t);
      return (oa << 24) | (or << 16) | (og << 8) | ob;
   }
}
