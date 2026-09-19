package com.yucareux.tellusminimap.client.ui;

import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Compact spatial toggle: state is encoded by both position and color instead of text alone. */
public final class TellusToggleButton extends Button {
   private final Component label;
   private final BooleanSupplier state;
   private float knob;
   private long lastFrameNanos;
   private Component tooltip;
   private long hoverSinceNanos;

   public TellusToggleButton(int x, int y, int width, int height, Component label, BooleanSupplier state, OnPress onPress) {
      super(x, y, width, height, Component.empty(), onPress, DEFAULT_NARRATION);
      this.label = label == null ? Component.empty() : label;
      this.state = state;
      this.knob = state != null && state.getAsBoolean() ? 1.0F : 0.0F;
   }

   public TellusToggleButton withTooltip(Component tooltip) { this.tooltip = tooltip; return this; }

   @Override
   protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
      boolean on = this.state != null && this.state.getAsBoolean();
      this.setMessage(Component.empty().append(this.label).append(": ").append(Component.translatable(on ? "options.on" : "options.off")));
      float target = on ? 1.0F : 0.0F;
      if (com.yucareux.tellusminimap.client.map.ClientMapAnimationState.reducedMotion()) this.knob = target;
      else this.knob = TellusMotion.chase(this.knob, target, 20.0F, this.frameSeconds());

      int x = this.getX();
      int y = this.getY();
      int width = this.getWidth();
      int height = this.getHeight();
      boolean hoveredNow = this.active && this.isMouseOver(mouseX, mouseY);
      long nowNanos = System.nanoTime();
      if (hoveredNow) { if (this.hoverSinceNanos == 0L) this.hoverSinceNanos = nowNanos; }
      else this.hoverSinceNanos = 0L;
      boolean hot = this.active && this.isHoveredOrFocused();
      int track = on ? TellusUi.ACCENT_SURFACE : (hot ? TellusUi.SURFACE_HOVER : TellusUi.SURFACE);
      float opacity = this.active ? 1.0F : 0.50F;
      TellusUi.roundedRect(graphics, x, y, width, height, TellusMetrics.CORNER_SMALL, TellusUi.alpha(track, opacity));
      int knobSize = Math.max(8, height - 8);
      int travel = Math.max(0, width - knobSize - 8);
      int knobX = x + 4 + Math.round(travel * this.knob);
      int knobY = y + (height - knobSize) / 2;
      int knobColor = on ? TellusUi.ACCENT : TellusUi.SECONDARY;
      TellusUi.roundedRect(graphics, knobX, knobY, knobSize, knobSize, 2, TellusUi.alpha(knobColor, opacity));
      if (this.isFocused()) TellusUi.focusRing(graphics, x, y, width, height, 0.72F);
      if (this.tooltip != null && (this.isFocused() || (hoveredNow && nowNanos - this.hoverSinceNanos >= 320_000_000L))) {
         graphics.setTooltipForNextFrame(Minecraft.getInstance().font, this.tooltip, mouseX, mouseY);
      }
   }

   private float frameSeconds() {
      long now = System.nanoTime();
      float dt = this.lastFrameNanos == 0L ? 1.0F / 60.0F : (float)((now - this.lastFrameNanos) / 1_000_000_000.0);
      this.lastFrameNanos = now;
      return net.minecraft.util.Mth.clamp(dt, 1.0F / 240.0F, 0.10F);
   }
}
