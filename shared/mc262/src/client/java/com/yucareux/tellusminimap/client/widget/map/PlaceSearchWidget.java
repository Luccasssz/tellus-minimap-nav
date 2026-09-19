package com.yucareux.tellusminimap.client.widget.map;

import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusMetrics;
import com.yucareux.tellusminimap.client.ui.TellusMotion;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.world.data.source.Geocoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * Search field rendering and input facade over {@link PlaceSearchController}.
 *
 * <p>Async request ownership, debounce, cancellation and stale-result rejection live in the
 * controller; this widget keeps Minecraft GUI layout, selection and interaction behavior.</p>
 */
public class PlaceSearchWidget extends EditBox {
   private static final int SUGGESTION_HEIGHT = TellusMetrics.POPUP_ROW_HEIGHT;
   private static final int SUGGESTION_GAP = 3;
   private static final int SEARCH_TEXT_OFFSET_X = 6;
   private static final int SEARCH_BUTTON_WIDTH = 30;
   private static final int SUGGESTION_TEXT_PADDING = 8;
   private static final int SUGGESTION_SCROLL_PADDING = 14;
   private static final float SUGGESTION_SCROLL_SPEED = 24.0F;

   private final PlaceSearchController controller;
   private final List<Button> suggestionButtons = new ArrayList<>(PlaceSearchController.SUGGESTION_COUNT);
   private int selectedSuggestion = -1;
   private long renderedSuggestionVersion = -1L;
   private long observedInputVersion;
   private int suggestionScrollOffset;
   private float popupVisibility;
   private long lastFrameNanos;
   private long caretResetMillis = System.currentTimeMillis();

   public PlaceSearchWidget(int x, int y, int width, int height, Geocoder geocoder, SearchHandler searchHandler) {
      super(Minecraft.getInstance().font, x, y, width, height, Component.translatable("gui.tellus_minimap.search"));
      Objects.requireNonNull(searchHandler, "searchHandler");
      this.controller = new PlaceSearchController(
         Objects.requireNonNull(geocoder, "geocoder"),
         searchHandler::handle,
         task -> Minecraft.getInstance().execute(task),
         () -> this.getValue().trim()
      );
      this.setBordered(false);
      this.setMaxLength(256);
      this.setHint(Component.translatable("gui.tellus_minimap.search"));
   }

   public void tick() {
      if (this.controller.isClosed()) return;
      this.controller.tickInput(this.getValue());
      if (this.observedInputVersion != this.controller.inputVersion()) {
         this.observedInputVersion = this.controller.inputVersion();
         this.selectedSuggestion = -1;
         this.suggestionScrollOffset = 0;
      }
      this.syncSuggestionButtons();
   }

   @Override
   public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
      this.syncSuggestionButtons();
      int x = this.getX();
      int y = this.getY();
      int width = this.getWidth();
      int height = this.getHeight();
      boolean suggestions = this.shouldShowSuggestions();
      float targetPopup = suggestions ? 1.0F : 0.0F;
      if (ClientMapAnimationState.reducedMotion()) this.popupVisibility = targetPopup;
      else this.popupVisibility = TellusMotion.chase(this.popupVisibility, targetPopup, TellusMotion.POPUP_SPEED, this.frameSeconds());

      TellusUi.elevatedCard(graphics, x, y, width, height, TellusUi.PANEL_GLASS, 1.0F);
      if (this.isFocused()) TellusUi.focusRing(graphics, x, y, width, height, 0.68F);

      graphics.pose().pushMatrix();
      graphics.pose().translate((float)SEARCH_TEXT_OFFSET_X, (height - 8) / 2.0F - 1.0F);
      graphics.enableScissor(x + 2, y + 1, x + width - SEARCH_BUTTON_WIDTH - 1, y + height - 1);
      super.extractWidgetRenderState(graphics, mouseX, mouseY, delta);
      graphics.disableScissor();
      graphics.pose().popMatrix();
      this.renderEndCaret(graphics);
      this.renderSearchButton(graphics, mouseX, mouseY);

      if (suggestions) {
         this.layoutSuggestionButtons();
         int visible = this.visibleSuggestionCount();
         if (visible > 0) {
            int popupY = this.getY() + this.getHeight() + SUGGESTION_GAP;
            int popupH = visible * SUGGESTION_HEIGHT + TellusMetrics.POPUP_PADDING * 2;
            float reveal = Math.max(0.08F, this.popupVisibility);
            int slide = ClientMapAnimationState.reducedMotion() ? 0 : Math.round((1.0F - TellusUi.easeOutCubic(reveal)) * 4.0F);
            TellusUi.elevatedCard(graphics, x, popupY + slide, width, popupH, TellusUi.PANEL_GLASS, reveal);
            for (Button button : this.suggestionButtons) {
               if (button.visible) {
                  button.setY(button.getY() + slide);
                  button.extractRenderState(graphics, mouseX, mouseY, delta);
                  button.setY(button.getY() - slide);
               }
            }
         }
      } else if (this.shouldShowStatusLine()) {
         this.renderStatusLine(graphics);
      } else if (this.shouldShowSubmitHint()) {
         this.renderSubmitHint(graphics, mouseX, mouseY);
      }
   }

   private void renderSearchButton(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
      int x = this.getX() + this.getWidth() - SEARCH_BUTTON_WIDTH;
      int y = this.getY();
      boolean hovered = mouseX >= x && mouseX < x + SEARCH_BUTTON_WIDTH && mouseY >= y && mouseY < y + this.getHeight();
      graphics.fill(x, y + 4, x + 1, y + this.getHeight() - 4, TellusUi.DIVIDER);
      if (hovered) TellusUi.roundedRect(graphics, x + 3, y + 3, SEARCH_BUTTON_WIDTH - 6, this.getHeight() - 6, 2, TellusUi.SURFACE_HOVER);
      State state = this.state();
      int centerX = x + SEARCH_BUTTON_WIDTH / 2;
      int centerY = y + this.getHeight() / 2 - 1;
      if (state == State.SUGGESTING || state == State.SEARCHING || state == State.WAITING_SUGGESTIONS) {
         TellusUi.spinner(graphics, centerX, centerY, 3, TellusUi.SECONDARY, 1.0F);
      } else if (state == State.SERVER_ERROR || state == State.ERROR || state == State.TIMEOUT || state == State.OFFLINE) {
         TellusIcons.draw(graphics, TellusIcons.Glyph.WARNING, centerX - 6, centerY - 6, TellusUi.ERROR);
      } else {
         this.drawSearchGlyph(graphics, centerX, centerY);
      }
      if (hovered) graphics.setTooltipForNextFrame(Minecraft.getInstance().font, this.stateMessage(), mouseX, mouseY);
   }

   @Override
   public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) { double mouseX = event.x(), mouseY = event.y(); int button = event.button();
      if (!this.visible || this.controller.isClosed()) return false;
      this.caretResetMillis = System.currentTimeMillis();
      this.syncSuggestionButtons();
      if (this.shouldShowSuggestions() && button == 0) {
         for (Button suggestionButton : this.suggestionButtons) {
            if (suggestionButton.mouseClicked(event, doubleClick)) return true;
         }
      }
      if (button == 0 && this.isSubmitHint(mouseX, mouseY) && this.state() != State.NOT_FOUND) {
         this.setFocused(true);
         this.handleAccept();
         return true;
      }
      if (button == 0 && this.isSearchButton(mouseX, mouseY)) {
         this.setFocused(true);
         this.handleAccept();
         return true;
      }
      if (button == 0 && mouseX >= this.getX() && mouseX < this.getX() + this.getWidth() - SEARCH_BUTTON_WIDTH
         && mouseY >= this.getY() && mouseY < this.getY() + this.getHeight()) {
         // Treat the whole visual text area (including placeholder text/padding) as the editor.
         this.setFocused(true);
         super.mouseClicked(event, doubleClick);
         return true;
      }
      return super.mouseClicked(event, doubleClick);
   }

   @Override
   public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) { double mouseX = event.x(), mouseY = event.y(); int button = event.button();
      if (this.shouldShowSuggestions()) {
         for (Button suggestionButton : this.suggestionButtons) {
            if (suggestionButton.mouseReleased(event)) return true;
         }
      }
      return super.mouseReleased(event);
   }

   /** Minecraft 1.20.1 scroll signature. */
   public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
      return this.handleMouseScrolled(mouseX, mouseY, amount);
   }

   /** Minecraft 1.21.1 scroll signature. Horizontal wheel input is ignored. */
   public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
      return this.handleMouseScrolled(mouseX, mouseY, verticalAmount);
   }

   public boolean handleMouseScrolled(double mouseX, double mouseY, double verticalAmount) {
      if (!this.shouldShowSuggestions() || !this.isOverSuggestionPopup(mouseX, mouseY)) return false;
      if (verticalAmount != 0.0) {
         int direction = verticalAmount > 0.0 ? -1 : 1;
         this.suggestionScrollOffset = Math.max(0, Math.min(this.maxSuggestionScrollOffset(), this.suggestionScrollOffset + direction));
         this.layoutSuggestionButtons();
      }
      // The popup owns wheel input even at its ends so the map underneath never unexpectedly zooms.
      return true;
   }

   @Override
   public boolean isMouseOver(double mouseX, double mouseY) {
      if (super.isMouseOver(mouseX, mouseY)) return true;
      if (this.shouldShowSuggestions()) {
         for (Button button : this.suggestionButtons) {
            if (button.isMouseOver(mouseX, mouseY)) return true;
         }
      }
      return this.isSubmitHint(mouseX, mouseY);
   }

   @Override
   public boolean keyPressed(net.minecraft.client.input.KeyEvent event) { int keyCode = event.key(), scanCode = event.scancode(), modifiers = event.modifiers();
      if (!this.isFocused() || this.controller.isClosed()) return false;
      this.caretResetMillis = System.currentTimeMillis();
      if (keyCode == 256) { // Escape
         this.setValue("");
         this.controller.escape();
         this.selectedSuggestion = -1;
         this.syncSuggestionButtons();
         return true;
      }
      int suggestionCount = this.controller.suggestions().size();
      if (keyCode == 264 && suggestionCount > 0) { // Down
         this.selectedSuggestion = this.selectedSuggestion < 0 ? 0 : (this.selectedSuggestion + 1) % suggestionCount;
         this.ensureSelectedSuggestionVisible();
         this.updateSuggestionSelection();
         return true;
      }
      if (keyCode == 265 && suggestionCount > 0) { // Up
         this.selectedSuggestion = this.selectedSuggestion < 0 ? suggestionCount - 1 : Math.floorMod(this.selectedSuggestion - 1, suggestionCount);
         this.ensureSelectedSuggestionVisible();
         this.updateSuggestionSelection();
         return true;
      }
      if (keyCode == 257 || keyCode == 335) { // Enter
         List<Geocoder.Suggestion> suggestions = this.controller.suggestions();
         if (this.selectedSuggestion >= 0 && this.selectedSuggestion < suggestions.size()) {
            this.acceptSuggestion(suggestions.get(this.selectedSuggestion));
         } else {
            this.handleAccept();
         }
         return true;
      }
      boolean handled = super.keyPressed(event);
      if (handled) this.controller.typing();
      return handled;
   }

   @Override
   public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
      boolean handled = super.charTyped(event);
      if (handled) {
         this.caretResetMillis = System.currentTimeMillis();
         this.controller.typing();
      }
      return handled;
   }

   public State state() {
      return State.valueOf(this.controller.state().name());
   }

   public Component stateMessage() {
      return Component.translatable("gui.tellus_minimap.search.state." + this.state().id());
   }

   public void close() {
      if (this.controller.isClosed()) return;
      this.controller.close();
      this.suggestionButtons.clear();
      this.selectedSuggestion = -1;
      this.suggestionScrollOffset = 0;
      this.renderedSuggestionVersion = this.controller.suggestionVersion();
   }

   private void handleAccept() {
      String text = this.getValue().trim();
      if (text.isEmpty() || this.controller.isClosed()) return;
      this.controller.prepareAccept();
      this.syncSuggestionButtons();
      Coordinate coordinate = parseCoordinate(text);
      if (coordinate != null) {
         this.controller.acceptCoordinate(coordinate.latitude(), coordinate.longitude(), "");
         return;
      }
      this.controller.search(text);
   }

   private void acceptSuggestion(Geocoder.Suggestion suggestion) {
      String displayName = AddressLabel.normalizePoliticalDisplayText(Objects.requireNonNull(suggestion.displayName(), "suggestionDisplayName"));
      this.setValue(displayName);
      SearchHistoryStore.INSTANCE.remember(suggestion);
      this.controller.acceptSuggestion(suggestion, displayName);
      this.selectedSuggestion = -1;
      this.syncSuggestionButtons();
   }

   private void syncSuggestionButtons() {
      long version = this.controller.suggestionVersion();
      if (this.renderedSuggestionVersion == version) return;
      this.renderedSuggestionVersion = version;
      this.rebuildSuggestionButtons(this.controller.suggestions());
   }

   private void rebuildSuggestionButtons(List<Geocoder.Suggestion> suggestions) {
      this.suggestionButtons.clear();
      if (suggestions.isEmpty()) {
         this.selectedSuggestion = -1;
         this.suggestionScrollOffset = 0;
         return;
      }
      for (int i = 0; i < suggestions.size(); i++) {
         Geocoder.Suggestion suggestion = suggestions.get(i);
         String displayName = AddressLabel.normalizePoliticalDisplayText(Objects.requireNonNull(suggestion.displayName(), "suggestionDisplayName"));
         String context = AddressLabel.normalizePoliticalDisplayText(Objects.requireNonNullElse(suggestion.context(), ""));
         int index = i;
         Button button = new SuggestionButton(0, 0, 0, SUGGESTION_HEIGHT, Component.literal(displayName), Component.literal(context), pressed -> {
            this.selectedSuggestion = index;
            this.acceptSuggestion(suggestion);
         });
         this.suggestionButtons.add(button);
      }
      this.layoutSuggestionButtons();
   }

   private void updateSuggestionSelection() {
      for (int i = 0; i < this.suggestionButtons.size(); i++) {
         this.suggestionButtons.get(i).setFocused(i == this.selectedSuggestion);
      }
   }

   private void layoutSuggestionButtons() {
      int x = this.getX();
      int originY = this.getY() + this.getHeight() + SUGGESTION_GAP + TellusMetrics.POPUP_PADDING;
      int width = this.getWidth();
      int stride = SUGGESTION_HEIGHT;
      int visibleCount = this.visibleSuggestionCount();
      this.suggestionScrollOffset = Math.max(0, Math.min(this.maxSuggestionScrollOffset(), this.suggestionScrollOffset));
      for (int i = 0; i < this.suggestionButtons.size(); i++) {
         Button button = this.suggestionButtons.get(i);
         boolean inWindow = i >= this.suggestionScrollOffset && i < this.suggestionScrollOffset + visibleCount;
         button.visible = inWindow;
         button.setX(x);
         button.setY(originY + (i - this.suggestionScrollOffset) * stride);
         button.setWidth(width);
      }
   }

   private int visibleSuggestionCount() {
      return Math.min(this.controller.suggestions().size(), this.suggestionCapacity());
   }

   private int suggestionCapacity() {
      int originY = this.getY() + this.getHeight() + SUGGESTION_GAP + TellusMetrics.POPUP_PADDING;
      int guiHeight = Minecraft.getInstance().getWindow().getGuiScaledHeight();
      int popupBottom = Math.max(originY, guiHeight - 42);
      int stride = SUGGESTION_HEIGHT;
      return Math.max(1, (popupBottom - originY + SUGGESTION_GAP) / stride);
   }

   private int maxSuggestionScrollOffset() {
      return Math.max(0, this.controller.suggestions().size() - this.visibleSuggestionCount());
   }

   private void ensureSelectedSuggestionVisible() {
      int visible = this.visibleSuggestionCount();
      if (visible <= 0 || this.selectedSuggestion < 0) return;
      if (this.selectedSuggestion < this.suggestionScrollOffset) {
         this.suggestionScrollOffset = this.selectedSuggestion;
      } else if (this.selectedSuggestion >= this.suggestionScrollOffset + visible) {
         this.suggestionScrollOffset = this.selectedSuggestion - visible + 1;
      }
      this.suggestionScrollOffset = Math.max(0, Math.min(this.maxSuggestionScrollOffset(), this.suggestionScrollOffset));
      this.layoutSuggestionButtons();
   }

   private boolean isOverSuggestionPopup(double mouseX, double mouseY) {
      if (!this.shouldShowSuggestions()) return false;
      int visible = this.visibleSuggestionCount();
      if (visible <= 0) return false;
      int top = this.getY() + this.getHeight() + SUGGESTION_GAP;
      int height = visible * SUGGESTION_HEIGHT + TellusMetrics.POPUP_PADDING * 2;
      return mouseX >= this.getX() && mouseX < this.getX() + this.getWidth()
         && mouseY >= top && mouseY < top + height;
   }

   private boolean shouldShowSuggestions() {
      return this.isFocused() && !this.controller.suggestions().isEmpty();
   }

   private boolean shouldShowStatusLine() {
      if (!this.isFocused() || this.shouldShowSuggestions()) return false;
      State state = this.state();
      return state == State.SEARCHING || state == State.NOT_FOUND || state == State.OFFLINE
         || state == State.TIMEOUT || state == State.RATE_LIMITED || state == State.SERVER_ERROR || state == State.ERROR;
   }

   private void renderStatusLine(GuiGraphicsExtractor graphics) {
      int x = this.getX();
      int y = this.getY() + this.getHeight() + SUGGESTION_GAP;
      int width = this.getWidth();
      int height = 23;
      State state = this.state();
      boolean error = state == State.OFFLINE || state == State.TIMEOUT || state == State.RATE_LIMITED
         || state == State.SERVER_ERROR || state == State.ERROR;
      TellusUi.elevatedCard(graphics, x, y, width, height, TellusUi.PANEL_GLASS, 1.0F);
      if (state == State.SEARCHING) TellusUi.spinner(graphics, x + 11, y + 11, 3, TellusUi.SECONDARY, 1.0F);
      else TellusIcons.draw(graphics, error ? TellusIcons.Glyph.WARNING : TellusIcons.Glyph.INFO, x + 6, y + 5, 12, error ? TellusUi.WARNING : TellusUi.SECONDARY);
      String text = Minecraft.getInstance().font.plainSubstrByWidth(this.stateMessage().getString(), Math.max(20, width - 30));
      graphics.text(Minecraft.getInstance().font, text, x + 24, y + 7, error ? TellusUi.WARNING : TellusUi.SECONDARY, false);
   }

   /** Minecraft draws an underscore when the caret sits at the end of an EditBox. TM52.2 covers
    * that terminal glyph and draws the same thin vertical caret used while editing inside text. */
   private void renderEndCaret(GuiGraphicsExtractor graphics) {
      if (!this.isFocused() || this.getValue().isEmpty()) return;
      int cursor;
      try { cursor = this.getCursorPosition(); }
      catch (RuntimeException ignored) { return; }
      if (cursor != this.getValue().length()) return;
      long elapsed = Math.max(0L, System.currentTimeMillis() - this.caretResetMillis);
      boolean visible = (elapsed / 550L) % 2L == 0L;
      int available = Math.max(1, this.getWidth() - SEARCH_BUTTON_WIDTH - SEARCH_TEXT_OFFSET_X - 6);
      String prefix = this.getValue().substring(0, Math.max(0, Math.min(cursor, this.getValue().length())));
      int textWidth = Minecraft.getInstance().font.width(prefix);
      if (textWidth > available - 2) return; // EditBox is horizontally scrolled; keep its native caret.
      int caretX = this.getX() + SEARCH_TEXT_OFFSET_X + textWidth;
      int top = this.getY() + Math.max(3, (this.getHeight() - 10) / 2);
      // Cover the native terminal underscore only in the empty area after the text.
      graphics.fill(caretX, top, Math.min(this.getX() + this.getWidth() - SEARCH_BUTTON_WIDTH - 2, caretX + 7), top + 10, TellusUi.PANEL_GLASS);
      if (visible) graphics.fill(caretX, top, caretX + 1, top + 10, TellusUi.TEXT);
   }

   private boolean shouldShowSubmitHint() {
      if (!this.isFocused() || this.getValue().trim().isEmpty() || this.shouldShowSuggestions()) return false;
      State state = this.state();
      return state != State.IDLE && state != State.FOUND && state != State.READY && state != State.SEARCHING;
   }

   private void renderSubmitHint(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
      int x = this.getX();
      int y = this.getY() + this.getHeight() + SUGGESTION_GAP;
      int width = this.getWidth();
      int height = 27;
      boolean hovered = this.isSubmitHint(mouseX, mouseY);
      TellusUi.elevatedCard(graphics, x, y, width, height, TellusUi.PANEL_GLASS, 1.0F);
      if (hovered && this.state() != State.NOT_FOUND) {
         TellusUi.roundedRect(graphics, x + 3, y + 2, width - 6, height - 4, 2, TellusUi.SURFACE_HOVER);
      }
      State state = this.state();
      TellusIcons.Glyph glyph = state == State.NOT_FOUND ? TellusIcons.Glyph.INFO
         : (state == State.OFFLINE || state == State.TIMEOUT || state == State.SERVER_ERROR || state == State.ERROR)
            ? TellusIcons.Glyph.WARNING : TellusIcons.Glyph.SEARCH;
      int color = glyph == TellusIcons.Glyph.WARNING ? TellusUi.WARNING : TellusUi.SECONDARY;
      TellusIcons.draw(graphics, glyph, x + 7, y + 7, 12, color);
      Component hint = state == State.NOT_FOUND
         ? Component.translatable("gui.tellus_minimap.search.no_results_hint")
         : Component.translatable("gui.tellus_minimap.search.submit_hint", this.getValue().trim());
      String fitted = Minecraft.getInstance().font.plainSubstrByWidth(hint.getString(), Math.max(20, width - 30));
      graphics.text(Minecraft.getInstance().font, fitted, x + 24, y + 9, TellusUi.SECONDARY, false);
   }

   private boolean isSubmitHint(double mouseX, double mouseY) {
      if (!this.shouldShowSubmitHint()) return false;
      int top = this.getY() + this.getHeight() + SUGGESTION_GAP;
      return mouseX >= this.getX() && mouseX < this.getX() + this.getWidth()
         && mouseY >= top && mouseY < top + 27;
   }

   private void drawSearchGlyph(GuiGraphicsExtractor graphics, int centerX, int centerY) {
      TellusIcons.draw(graphics, TellusIcons.Glyph.SEARCH, centerX - 6, centerY - 6, TellusUi.TEXT);
   }

   private boolean isSearchButton(double mouseX, double mouseY) {
      int buttonX = this.getX() + this.getWidth() - SEARCH_BUTTON_WIDTH;
      return mouseX >= buttonX && mouseX < this.getX() + this.getWidth()
         && mouseY >= this.getY() && mouseY < this.getY() + this.getHeight();
   }

   private float frameSeconds() {
      long now = System.nanoTime();
      float seconds = this.lastFrameNanos == 0L ? 1.0F / 60.0F : (float)((now - this.lastFrameNanos) / 1_000_000_000.0);
      this.lastFrameNanos = now;
      return net.minecraft.util.Mth.clamp(seconds, 1.0F / 240.0F, 0.10F);
   }

   private static boolean validCoordinate(double latitude, double longitude) {
      return Double.isFinite(latitude)
         && Double.isFinite(longitude)
         && latitude >= -SlippyMapPoint.MAX_MERCATOR_LATITUDE
         && latitude <= SlippyMapPoint.MAX_MERCATOR_LATITUDE
         && longitude >= -180.0
         && longitude <= 180.0;
   }

   private static Coordinate parseCoordinate(String text) {
      String normalized = text.trim().replace(';', ',');
      String[] parts = normalized.contains(",") ? normalized.split("\\s*,\\s*") : normalized.split("\\s+");
      if (parts.length != 2) return null;
      try {
         double latitude = Double.parseDouble(parts[0]);
         double longitude = Double.parseDouble(parts[1]);
         if (!validCoordinate(latitude, longitude)) return null;
         return new Coordinate(latitude, longitude);
      } catch (NumberFormatException ignored) {
         return null;
      }
   }

   public interface SearchHandler {
      void handle(double latitude, double longitude, String preferredTitle);
   }

   /** Compatibility-facing state enum retained on the widget public API. */
   public enum State {
      IDLE("idle", TellusUi.SURFACE),
      TYPING("typing", TellusUi.SURFACE),
      WAITING_SUGGESTIONS("waiting", TellusUi.SURFACE),
      SUGGESTING("suggesting", TellusUi.SURFACE),
      READY("ready", TellusUi.SURFACE),
      SEARCHING("searching", TellusUi.SURFACE),
      FOUND("found", TellusUi.SURFACE),
      NOT_FOUND("not_found", TellusUi.SURFACE),
      OFFLINE("offline", TellusUi.SURFACE),
      TIMEOUT("timeout", TellusUi.SURFACE),
      RATE_LIMITED("rate_limited", TellusUi.SURFACE),
      SERVER_ERROR("server_error", TellusUi.SURFACE),
      CANCELLED("cancelled", TellusUi.SURFACE),
      ERROR("error", TellusUi.SURFACE);

      private final String id;
      private final int backgroundColor;

      State(String id, int backgroundColor) {
         this.id = id;
         this.backgroundColor = backgroundColor;
      }

      public String id() {
         return this.id;
      }

      public int backgroundColor() {
         return this.backgroundColor;
      }
   }

   private record Coordinate(double latitude, double longitude) {}

   private static final class SuggestionButton extends Button {
      private final Component context;
      private long scrollStartMillis = System.currentTimeMillis();
      private boolean wasHovering;

      private SuggestionButton(int x, int y, int width, int height, Component message, Component context, OnPress onPress) {
         super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
         this.context = context == null ? Component.empty() : context;
      }

      @Override
      protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
         boolean selected = this.isHoveredOrFocused();
         if (selected) {
            TellusUi.roundedRect(graphics, this.getX() + 3, this.getY() + 1, this.getWidth() - 6, this.getHeight() - 2, 2, TellusUi.SURFACE_HOVER);
            graphics.fill(this.getX() + 3, this.getY() + 5, this.getX() + 5, this.getY() + this.getHeight() - 5, TellusUi.ACCENT);
         }
         Component message = this.getMessage();
         int textWidth = Minecraft.getInstance().font.width(message);
         int availableWidth = Math.max(0, this.getWidth() - SUGGESTION_SCROLL_PADDING - 4);
         int textX = this.getX() + SUGGESTION_TEXT_PADDING + (selected ? 2 : 0);
         boolean hasContext = !this.context.getString().isBlank();
         int textY = this.getY() + (hasContext ? 5 : (this.getHeight() - 9) / 2);
         int contextY = this.getY() + 18;
         int color = this.active ? TellusUi.TEXT : TellusUi.MUTED;
         float offset = 0.0F;
         boolean hoveringText = mouseX >= textX && mouseX <= textX + availableWidth
            && mouseY >= this.getY() && mouseY <= this.getY() + this.getHeight();
         if (hoveringText && !this.wasHovering) this.scrollStartMillis = System.currentTimeMillis();
         this.wasHovering = hoveringText;
         if (!ClientMapAnimationState.reducedMotion() && textWidth > availableWidth && hoveringText) {
            float overflow = textWidth - availableWidth;
            float span = overflow + SUGGESTION_SCROLL_PADDING;
            float cycle = span * 2.0F;
            double elapsedSeconds = (System.currentTimeMillis() - this.scrollStartMillis) / 1000.0;
            double position = elapsedSeconds * SUGGESTION_SCROLL_SPEED % cycle;
            if (position > span) position = cycle - position;
            offset = (float)position;
         }
         graphics.enableScissor(this.getX() + 4, this.getY() + 2, this.getX() + this.getWidth() - 4, this.getY() + this.getHeight() - 2);
         graphics.text(Minecraft.getInstance().font, message, textX - Math.round(offset), textY, color, false);
         if (hasContext) {
            String contextText = Minecraft.getInstance().font.plainSubstrByWidth(this.context.getString(), availableWidth);
            graphics.text(Minecraft.getInstance().font, contextText, textX, contextY, this.active ? TellusUi.SECONDARY : TellusUi.MUTED, false);
         }
         graphics.disableScissor();
      }
   }
}
