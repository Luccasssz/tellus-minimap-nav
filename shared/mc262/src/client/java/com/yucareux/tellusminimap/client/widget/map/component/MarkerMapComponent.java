package com.yucareux.tellusminimap.client.widget.map.component;

import com.yucareux.tellusminimap.client.compat.ModernDraw;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import com.yucareux.tellusminimap.client.ui.TellusMotion;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.client.widget.map.SlippyMap;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

/** Map target marker with a restrained drop-and-focus animation when a new place is selected. */
public class MarkerMapComponent implements MapComponent {
   private static final Identifier WIDGETS_TEXTURE = Objects.requireNonNull(TellusMinimap.id("textures/gui/widgets.png"), "widgetsTexture");
   private static final int TEXTURE_SIZE = 256;
   private static final int MARKER_SIZE = 16;
   private static final long DROP_NANOS = 220_000_000L;
   private static final long PULSE_NANOS = 450_000_000L;

   private SlippyMapPoint marker;
   private boolean canMove;
   private float offsetX = 0.0F;
   private float offsetY = 32.0F;
   private boolean visible = true;
   private Consumer<SlippyMapPoint> moveListener;
   private long animationStartNanos = System.nanoTime();
   private boolean dragging;
   private float dragLift;
   private long lastDrawNanos;

   public MarkerMapComponent(SlippyMapPoint marker) {
      this.marker = marker;
   }

   public MarkerMapComponent() {
      this(null);
   }

   public MarkerMapComponent allowMovement() {
      this.canMove = true;
      return this;
   }

   public MarkerMapComponent onMove(Consumer<SlippyMapPoint> listener) {
      this.moveListener = listener;
      return this;
   }

   @Override
   public void onDrawMap(SlippyMap map, GuiGraphicsExtractor graphics, int mouseX, int mouseY, SlippyMapPoint mouse) {
      if (this.marker == null || !this.visible) return;

      int scale = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
      SlippyMapPoint renderMarker = map.toProviderPoint(this.marker);
      int markerX = map.nearestWrappedPixelX(renderMarker.getX(map.getCameraZoom())) - map.getCameraX();
      int markerY = renderMarker.getY(map.getCameraZoom()) - map.getCameraY();
      int guiMarkerX = markerX / scale;
      int guiMarkerY = markerY / scale;

      float dt = this.frameSeconds();
      float liftTarget = this.dragging ? 1.0F : 0.0F;
      if (ClientMapAnimationState.reducedMotion()) this.dragLift = liftTarget;
      else this.dragLift = TellusMotion.chase(this.dragLift, liftTarget, 20.0F, dt);

      float drop = 1.0F;
      long elapsed = Math.max(0L, System.nanoTime() - this.animationStartNanos);
      if (!ClientMapAnimationState.reducedMotion()) {
         float t = Mth.clamp((float)(elapsed / (double)DROP_NANOS), 0.0F, 1.0F);
         drop = TellusMotion.easeOutBack(t);
         this.renderFocusPulse(graphics, guiMarkerX, guiMarkerY - MARKER_SIZE / 2, elapsed);
      }
      int dropOffset = Math.round((1.0F - Math.min(drop, 1.0F)) * 9.0F) - Math.round(this.dragLift * 3.0F);
      int shadowWidth = 8 + Math.round(Math.max(0.0F, 1.0F - Math.min(drop, 1.0F)) * 3.0F) + Math.round(this.dragLift * 4.0F);
      graphics.fill(guiMarkerX - shadowWidth / 2, guiMarkerY - 2, guiMarkerX + shadowWidth / 2, guiMarkerY, TellusUi.alpha(0xFF000000, 0.28F));
      ModernDraw.blit(graphics, WIDGETS_TEXTURE, guiMarkerX - MARKER_SIZE / 2, guiMarkerY - MARKER_SIZE + dropOffset, MARKER_SIZE, MARKER_SIZE, this.offsetX, this.offsetY, MARKER_SIZE, MARKER_SIZE, TEXTURE_SIZE, TEXTURE_SIZE, 0xFFFFFFFF);
   }

   private void renderFocusPulse(GuiGraphicsExtractor graphics, int centerX, int centerY, long elapsed) {
      if (elapsed < DROP_NANOS || elapsed > DROP_NANOS + PULSE_NANOS) return;
      float t = Mth.clamp((float)((elapsed - DROP_NANOS) / (double)PULSE_NANOS), 0.0F, 1.0F);
      float eased = TellusUi.easeOutCubic(t);
      int radius = 7 + Math.round(eased * 8.0F);
      float opacity = (1.0F - t) * 0.62F;
      graphics.outline(centerX - radius, centerY - radius, radius * 2, radius * 2, TellusUi.alpha(TellusUi.ACCENT, opacity));
   }

   @Override
   public boolean onMouseClicked(SlippyMap map, SlippyMapPoint mouse, int button) {
      if (!this.canMove || button != 0 || this.marker == null || !this.visible) return false;
      int scale = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
      SlippyMapPoint providerMarker = map.toProviderPoint(this.marker);
      SlippyMapPoint providerMouse = map.toProviderPoint(mouse);
      int markerX = map.nearestWrappedPixelX(providerMarker.getX(map.getCameraZoom()));
      int mouseX = map.nearestWrappedPixelX(providerMouse.getX(map.getCameraZoom()));
      int dx = markerX - mouseX;
      int dy = providerMarker.getY(map.getCameraZoom()) - providerMouse.getY(map.getCameraZoom());
      int threshold = 12 * scale;
      if ((long)dx * dx + (long)dy * dy > (long)threshold * threshold) return false;
      this.dragging = true;
      return true;
   }

   @Override
   public boolean onMouseDragged(SlippyMap map, SlippyMapPoint mouse, int button) {
      if (!this.dragging || button != 0) return false;
      this.marker = mouse;
      return true;
   }

   @Override
   public boolean onMouseReleased(SlippyMap map, SlippyMapPoint mouse, int button) {
      if (!this.canMove) return false;
      boolean wasDragging = this.dragging;
      this.dragging = false;
      this.marker = mouse;
      this.restartAnimation();
      if (this.moveListener != null) this.moveListener.accept(mouse);
      return true;
   }

   public void moveMarker(double latitude, double longitude) {
      boolean changed = this.marker == null
         || Math.abs(this.marker.getLatitude() - latitude) > 0.0000001
         || Math.abs(this.marker.getLongitude() - longitude) > 0.0000001;
      this.marker = new SlippyMapPoint(latitude, longitude);
      if (changed) this.restartAnimation();
   }

   public SlippyMapPoint getMarker() {
      return this.marker;
   }

   public void setOffsetX(float x) {
      this.offsetX = x;
   }

   public void setOffsetY(float y) {
      this.offsetY = y;
   }

   public void setVisible(boolean visible) {
      if (visible && !this.visible) this.restartAnimation();
      if (!visible) this.dragging = false;
      this.visible = visible;
   }

   public boolean isVisible() {
      return this.visible;
   }

   public boolean isDragging() {
      return this.dragging;
   }

   private float frameSeconds() {
      long now = System.nanoTime();
      float seconds = this.lastDrawNanos == 0L ? 1.0F / 60.0F : (float)((now - this.lastDrawNanos) / 1_000_000_000.0);
      this.lastDrawNanos = now;
      return Mth.clamp(seconds, 1.0F / 240.0F, 0.10F);
   }

   private void restartAnimation() {
      this.animationStartNanos = System.nanoTime();
   }
}
