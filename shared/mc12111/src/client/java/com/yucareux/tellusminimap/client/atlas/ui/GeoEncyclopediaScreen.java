package com.yucareux.tellusminimap.client.atlas.ui;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.DistanceFormatter;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;

import com.yucareux.tellusminimap.client.atlas.GeoArticle;
import com.yucareux.tellusminimap.client.atlas.GeoPhoto;
import com.yucareux.tellusminimap.client.atlas.GeoSection;
import com.yucareux.tellusminimap.client.atlas.GeoVideo;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/**
 * Full in-game geographic encyclopedia.
 *
 * <p>The existing overview remains at the top. Full-screen-only work (precise town/village/marine
 * context, multiple scenery photos, extended article sections and video metadata) is layered below
 * it and loaded lazily. The marker card never pays these costs.</p>
 */
public final class GeoEncyclopediaScreen extends Screen {
   private final Screen parent;
   private final double latitude;
   private final double longitude;
   private final GeoEncyclopediaController controller;
   private long photoMediaVersion = Long.MIN_VALUE;
   private Button retryButton;
   private int scroll;
   private float visualScroll;
   private int maxScroll;
   private long lastScrollFrameNanos;
   private boolean preservePhotoSessionOnRemove;
   private boolean scrollbarDragging;
   private double scrollbarDragOffsetY;

   private final PhotoCarousel photoCarousel = new PhotoCarousel(960, false, false);
   private final List<VideoHitbox> videoHitboxes = new ArrayList<>();
   private PhotoHitbox photoHitbox;
   private final Map<WrapKey, List<FormattedCharSequence>> wrapCache = new LinkedHashMap<>(128, 0.75F, true) {
      @Override protected boolean removeEldestEntry(Map.Entry<WrapKey, List<FormattedCharSequence>> eldest) {
         return size() > 192;
      }
   };

   public GeoEncyclopediaScreen(Screen parent, double latitude, double longitude) {
      this(parent, latitude, longitude, "", null);
   }

   public GeoEncyclopediaScreen(Screen parent, double latitude, double longitude, GeoArticle initialArticle) {
      this(parent, latitude, longitude, "", initialArticle);
   }

   public GeoEncyclopediaScreen(Screen parent, double latitude, double longitude, String preferredTitle, GeoArticle initialArticle) {
      super(Component.translatable("gui.tellus_minimap.encyclopedia"));
      this.parent = parent;
      this.latitude = latitude;
      this.longitude = longitude;
      String normalizedTitle = preferredTitle == null ? "" : preferredTitle.trim();
      this.controller = new GeoEncyclopediaController(latitude, longitude, normalizedTitle, initialArticle);
      this.controller.enableFullContent();
   }

   @Override
   protected void init() {
      this.clearWidgets();
      int panelW = Math.max(120, Math.min(720, this.width - 24));
      int panelX = Math.max(6, (this.width - panelW) / 2);
      int headerY = 14;
      int sideWidth = Math.min(84, Math.max(56, panelW / 6));
      this.addRenderableWidget(TellusButton.ghost(panelX + 12, headerY, sideWidth, 20, Component.translatable("gui.tellus_minimap.back"), b -> this.onClose()));
      this.retryButton = this.addRenderableWidget(TellusButton.surface(panelX + panelW - sideWidth - 12, headerY, sideWidth, 20,
         Component.translatable("gui.tellus_minimap.encyclopedia.retry"), b -> this.retryLookup()));
      this.retryButton.visible = this.controller.refreshing() || (this.controller.articleLookupSettled() && this.controller.contextFinished());

      this.controller.init();
      if (this.controller.mediaFinished()) this.photoMediaVersion = Long.MIN_VALUE;
      this.syncPhotoCarousel();
      this.scroll = Mth.clamp(this.scroll, 0, this.maxScroll);
      this.visualScroll = Mth.clamp(this.visualScroll, 0.0F, this.maxScroll);
      this.preservePhotoSessionOnRemove = false;
   }

   @Override
   public void tick() {
      super.tick();
      this.controller.tick(Math.round(this.visualScroll));
      this.syncPhotoCarousel();
      if (this.retryButton != null) {
         this.retryButton.visible = this.controller.refreshing() || (this.controller.articleLookupSettled() && this.controller.contextFinished());
         this.retryButton.active = this.controller.canRefresh();
         this.retryButton.setMessage(Component.translatable(this.controller.refreshing()
            ? "gui.tellus_minimap.encyclopedia.refreshing" : "gui.tellus_minimap.encyclopedia.retry"));
      }
   }

   private void syncPhotoCarousel() {
      long version = this.controller.mediaVersion();
      if (version == this.photoMediaVersion) return;
      this.photoMediaVersion = version;
      this.photoCarousel.setPhotos(this.controller.media().photos());
   }

   private void retryLookup() {
      if (!this.controller.canRefresh()) return;
      this.controller.retry();
      // Keep the last successful article, media and scroll position visible while fresh data loads.
      // A refresh may upgrade the page, but a temporary provider failure never turns a useful page blank.
      this.wrapCache.clear();
      if (this.retryButton != null) {
         this.retryButton.active = false;
         this.retryButton.setMessage(Component.translatable("gui.tellus_minimap.encyclopedia.refreshing"));
      }
   }

   /** Minecraft 1.20.1 scroll signature. */
   public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
      return this.handleMouseScrolled(amount);
   }

   /** Minecraft 1.21.1 scroll signature. Horizontal wheel input is ignored. */
   public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
      return this.handleMouseScrolled(verticalAmount);
   }

   private boolean handleMouseScrolled(double amount) {
      if (this.controller.article() == null) return false;
      if (amount < 0.0) this.controller.requestExpansionIfNeeded();
      if (this.maxScroll <= 0) return false;
      this.scroll = Mth.clamp(this.scroll - (int)Math.signum(amount) * 30, 0, this.maxScroll);
      if (this.scroll > 48) this.controller.requestExpansionIfNeeded();
      if (this.scroll > 180) this.controller.requestVideosIfNeeded();
      return true;
   }

   @Override
   public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) { double mouseX = event.x(), mouseY = event.y(); int button = event.button();
      if (button == 0) {
         ScrollbarMetrics scrollbar = this.scrollbarMetrics();
         if (this.controller.article() != null && this.maxScroll > 0 && scrollbar.containsTrack(mouseX, mouseY)) {
            this.scrollbarDragging = true;
            if (scrollbar.containsThumb(mouseX, mouseY)) {
               this.scrollbarDragOffsetY = mouseY - scrollbar.thumbY();
            } else {
               this.scrollbarDragOffsetY = scrollbar.thumbHeight() / 2.0;
               this.setScrollFromThumb(mouseY - this.scrollbarDragOffsetY, scrollbar);
            }
            return true;
         }
         if (this.photoHitbox != null && this.photoHitbox.contains(mouseX, mouseY)) {
            if (this.photoHitbox.previous(mouseX, mouseY)) {
               this.photoCarousel.previous();
            } else if (this.photoHitbox.next(mouseX, mouseY)) {
               this.photoCarousel.next();
            } else if (this.minecraft != null) {
               this.preservePhotoSessionOnRemove = true;
               this.minecraft.setScreen(new PhotoLightboxScreen(this, this.controller.media().photos(), Math.max(0, this.photoCarousel.currentIndex())));
            }
            return true;
         }
         for (VideoHitbox hitbox : this.videoHitboxes) {
            if (hitbox.contains(mouseX, mouseY)) {
               if (this.minecraft != null) {
                  this.preservePhotoSessionOnRemove = true;
                  this.minecraft.setScreen(new GeoVideoPlayerScreen(this, hitbox.video()));
               }
               return true;
            }
         }
      }
      return super.mouseClicked(event, doubleClick);
   }

   @Override
   public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dragX, double dragY) { double mouseX = event.x(), mouseY = event.y(); int button = event.button();
      if (button == 0 && this.scrollbarDragging && this.controller.article() != null && this.maxScroll > 0) {
         ScrollbarMetrics scrollbar = this.scrollbarMetrics();
         this.setScrollFromThumb(mouseY - this.scrollbarDragOffsetY, scrollbar);
         return true;
      }
      return super.mouseDragged(event, dragX, dragY);
   }

   @Override
   public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) { double mouseX = event.x(), mouseY = event.y(); int button = event.button();
      if (button == 0 && this.scrollbarDragging) {
         this.scrollbarDragging = false;
         return true;
      }
      return super.mouseReleased(event);
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      this.videoHitboxes.clear();
      this.photoHitbox = null;
      int panelW = Math.max(80, Math.min(720, this.width - 24));
      int panelX = Math.max(4, (this.width - panelW) / 2);
      int panelY = 12;
      int panelH = Math.max(90, this.height - 52);
      TellusUi.elevatedCard(graphics, panelX, panelY, panelW, panelH, TellusUi.PANEL_GLASS, 1.0F);
      Component headerTitle = this.controller.article() != null && !this.controller.selectedContextTitle().isBlank()
         ? Component.literal(this.controller.selectedContextTitle())
         : this.title;
      int titleMax = Math.max(40, panelW - 170);
      String header = this.font.plainSubstrByWidth(headerTitle.getString(), titleMax);
      graphics.drawCenteredString(this.font, header, this.width / 2, panelY + 18, TellusUi.TEXT);
      String refreshFeedback = this.controller.refreshFeedbackKey();
      if (!refreshFeedback.isBlank()) {
         graphics.drawCenteredString(this.font, Component.translatable(refreshFeedback), this.width / 2,
            panelY + 31, refreshFeedback.endsWith("failed") ? 0xFFFFB4A8 : TellusUi.SUCCESS);
      }
      if (this.controller.article() == null && (!this.controller.articleLookupSettled() || !this.controller.contextFinished())) {
         this.renderLoadingSkeleton(graphics, panelX, panelY, panelW, panelH);
      } else if (this.controller.article() == null) {
         int centerY = panelY + panelH / 2;
         int lineY = centerY - 22;
         if (this.controller.contextFinished() && !this.controller.selectedContextTitle().isBlank()) {
            graphics.drawCenteredString(this.font, this.controller.selectedContextTitle(), this.width / 2, lineY, 0xFFF3F6FA);
            lineY += 14;
            if (!this.controller.context().breadcrumb().isBlank()) {
               graphics.drawCenteredString(this.font, this.controller.context().breadcrumb(), this.width / 2, lineY, 0xFF9FB0C3);
               lineY += 14;
            }
         }
         Component unavailable = this.controller.selectedContextTitle().isBlank()
            ? Component.translatable("gui.tellus_minimap.encyclopedia.online_unavailable")
            : Component.translatable("gui.tellus_minimap.encyclopedia.unavailable");
         graphics.drawCenteredString(this.font, unavailable, this.width / 2, lineY, 0xFFD8DEE7);
         graphics.drawCenteredString(this.font, String.format(Locale.ROOT, "%.5f°, %.5f°", this.latitude, this.longitude), this.width / 2, lineY + 16, 0xFF8FA0B2);
      } else {
         this.updateSmoothScroll();
         int contentTop = this.contentTop(panelY);
         int contentBottom = panelY + panelH - 8;
         int integralScroll = (int)Math.floor(this.visualScroll);
         float fractionalScroll = this.visualScroll - integralScroll;
         graphics.pose().pushMatrix();
         graphics.pose().translate(0.0F, -fractionalScroll);
         int contentHeight = this.renderArticle(graphics, panelX + 14, contentTop - integralScroll, panelW - 28,
            contentTop, contentBottom, mouseX, Math.round(mouseY + fractionalScroll));
         graphics.pose().popMatrix();
         int viewport = Math.max(1, contentBottom - contentTop);
         this.maxScroll = Math.max(0, contentHeight - viewport);
         this.scroll = Mth.clamp(this.scroll, 0, this.maxScroll);
         this.visualScroll = Mth.clamp(this.visualScroll, 0.0F, this.maxScroll);
         this.renderScrollbar(graphics, this.scrollbarMetrics());
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   private int renderArticle(GuiGraphics graphics, int x, int y, int width, int clipTop, int clipBottom, int mouseX, int mouseY) {
      graphics.enableScissor(x, clipTop, x + width, clipBottom);
      int cursorY = y;
      boolean placeInfo = this.controller.article().isPlaceInfo();
      if (!placeInfo && !this.controller.media().photos().isEmpty() && !this.photoCarousel.allFailed()) {
         int imageH = Math.min(230, Math.max(112, width * 9 / 16));
         this.renderPhotoCarousel(graphics, x, cursorY, width, imageH);
         if (cursorY + imageH > clipTop && cursorY < clipBottom) {
            int hitTop = Math.max(cursorY, clipTop);
            int hitBottom = Math.min(cursorY + imageH, clipBottom);
            this.photoHitbox = new PhotoHitbox(x, hitTop, width, Math.max(0, hitBottom - hitTop), cursorY, imageH);
            boolean hovered = mouseX >= x && mouseX < x + width && mouseY >= hitTop && mouseY < hitBottom;
            if (hovered) {
               graphics.fill(x, cursorY + imageH - 22, x + Math.min(width, 126), cursorY + imageH, 0xA0151B22);
               TellusIcons.draw(graphics, TellusIcons.Glyph.INFO, x + 5, cursorY + imageH - 18, 12, TellusUi.SECONDARY);
               graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.photo_open"), x + 21, cursorY + imageH - 16, TellusUi.SECONDARY, false);
            }
            if (this.photoCarousel.photoCount() > 1) {
               int arrowY = cursorY + imageH / 2 - 14;
               graphics.fill(x + 5, arrowY, x + 33, arrowY + 28, 0x88303A46);
               graphics.fill(x + width - 33, arrowY, x + width - 5, arrowY + 28, 0x88303A46);
               TellusIcons.draw(graphics, TellusIcons.Glyph.CHEVRON_LEFT, x + 11, arrowY + 6, 16, TellusUi.SECONDARY);
               TellusIcons.draw(graphics, TellusIcons.Glyph.CHEVRON_RIGHT, x + width - 27, arrowY + 6, 16, TellusUi.SECONDARY);
            }
         }
         cursorY += imageH + 5;
         GeoPhoto displayed = this.currentPhoto();
         if (displayed != null && !displayed.caption().isBlank()) {
            cursorY = this.drawWrapped(graphics, displayed.caption(), x, cursorY, width, TellusUi.SECONDARY, 10, 4);
         }
         if (displayed != null) {
            String photoCredit = photoCredit(displayed);
            if (!photoCredit.isBlank()) cursorY = this.drawWrapped(graphics, photoCredit, x, cursorY, width, TellusUi.MUTED, 9, 3);
         }
         if (this.controller.media().photos().size() > 1) {
            String indexText = (Math.max(0, this.photoCarousel.currentIndex()) + 1) + " / " + this.photoCarousel.photoCount();
            graphics.drawString(this.font, indexText, x + width - this.font.width(indexText), cursorY, TellusUi.MUTED, false);
            cursorY += 10;
         }
         cursorY += 6;
      } else if (placeInfo) {
         Component kind = Component.translatable("gui.tellus_minimap.encyclopedia.place_info_badge");
         graphics.drawString(this.font, kind, x, cursorY, 0xFFE0B36A, false);
         cursorY += 14;
         cursorY = this.drawWrapped(graphics, Component.translatable("gui.tellus_minimap.encyclopedia.place_info_note").getString(),
            x, cursorY, width, 0xFF9FB0C3, 10, 4);
         cursorY += 5;
      }

      String selectedContextTitle = this.controller.selectedContextTitle();
      String displayTitle = !selectedContextTitle.isBlank() ? selectedContextTitle : this.controller.article().title();
      cursorY = this.drawWrapped(graphics, displayTitle, x, cursorY, width, 0xFFFFFFFF, 11, 4);
      cursorY += 3;
      if (!placeInfo && !displayTitle.equalsIgnoreCase(this.controller.article().title())) {
         Component fallback = Component.translatable("gui.tellus_minimap.encyclopedia.content_from", this.controller.article().title());
         for (FormattedCharSequence line : this.splitCached(fallback, width)) {
            graphics.drawString(this.font, line, x, cursorY, 0xFF8FA0B2, false);
            cursorY += 10;
         }
         cursorY += 2;
      }
      if (!this.controller.article().description().isBlank()) {
         cursorY = this.drawWrapped(graphics, this.controller.article().description(), x, cursorY, width, 0xFFBFC7D2, 10, 4);
         cursorY += 4;
      }
      if (Double.isFinite(this.controller.article().matchDistanceMeters()) && this.controller.article().matchDistanceMeters() > 100.0) {
         Component nearby = Component.translatable("gui.tellus_minimap.encyclopedia.nearby", DistanceFormatter.format(this.controller.article().matchDistanceMeters()));
         for (FormattedCharSequence line : this.splitCached(nearby, width)) {
            graphics.drawString(this.font, line, x, cursorY, 0xFFE0B36A, false);
            cursorY += 10;
         }
         cursorY += 2;
      }

      if (this.controller.contextFinished() && !this.controller.context().breadcrumb().isBlank()) {
         int contextColor = this.controller.context().water() ? 0xFF8AC6E8 : 0xFFC6D0DD;
         cursorY = this.drawWrapped(graphics, this.controller.context().breadcrumb(), x, cursorY, width, contextColor, 10, 6);
         cursorY += 2;
         String locality = this.controller.context().preciseLocality();
         if (!locality.isBlank() && !this.controller.context().water()) {
            Component precise = Component.translatable("gui.tellus_minimap.encyclopedia.precise_place", locality);
            for (FormattedCharSequence line : this.splitCached(precise, width)) {
               graphics.drawString(this.font, line, x, cursorY, 0xFF9FB0C3, false);
               cursorY += 10;
            }
            cursorY += 2;
         }
      }

      graphics.drawString(this.font, String.format(Locale.ROOT, "%.5f°, %.5f°", this.controller.article().latitude(), this.controller.article().longitude()), x, cursorY, 0xFF8FA0B2, false);
      cursorY += 18;
      cursorY = this.drawWrapped(graphics, this.controller.article().summary(), x, cursorY, width, 0xFFE8ECF1, 11, Integer.MAX_VALUE);
      cursorY += 10;

      int labelWidth = Math.min(130, Math.max(72, width / 3));
      int valueX = x + labelWidth + 8;
      int valueWidth = Math.max(40, width - labelWidth - 8);
      for (GeoArticle.GeoFact fact : this.controller.article().facts()) {
         var labelLines = this.splitCached(Component.literal(fact.label()), labelWidth);
         var valueLines = this.splitCached(Component.literal(fact.value()), valueWidth);
         int lines = Math.max(1, Math.max(labelLines.size(), valueLines.size()));
         for (int i = 0; i < lines; i++) {
            if (i < labelLines.size()) graphics.drawString(this.font, labelLines.get(i), x, cursorY + i * 10, 0xFF9CAABD, false);
            if (i < valueLines.size()) graphics.drawString(this.font, valueLines.get(i), valueX, cursorY + i * 10, 0xFFF0F3F6, false);
         }
         cursorY += lines * 10 + 4;
      }

      if (this.controller.expansionRequested() && !this.controller.expansionFinished()) {
         cursorY += 7;
         TellusUi.divider(graphics, x, cursorY, width);
         cursorY += 10;
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.details_loading"), x, cursorY, TellusUi.MUTED, false);
         cursorY += 14;
         TellusUi.skeletonBar(graphics, x, cursorY, Math.max(40, width * 9 / 10), 7, 1.0F);
         cursorY += 12;
         TellusUi.skeletonBar(graphics, x, cursorY, Math.max(40, width * 3 / 4), 7, 1.0F);
         cursorY += 16;
      }

      if (this.controller.expansionFinished() && !this.controller.expansion().sections().isEmpty()) {
         cursorY += 8;
         TellusUi.divider(graphics, x, cursorY, width);
         cursorY += 10;
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.details"), x, cursorY, TellusUi.TEXT, false);
         cursorY += 14;
         for (GeoSection section : this.controller.expansion().sections()) {
            if (!section.title().isBlank()) {
               cursorY = this.drawWrapped(graphics, section.title(), x, cursorY, width, 0xFFDCE5EF, 11, 4);
               cursorY += 2;
            }
            cursorY = this.drawWrapped(graphics, section.text(), x, cursorY, width, 0xFFC9D1DB, 10, Integer.MAX_VALUE);
            if (section.translated()) {
               graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.auto_translated"), x, cursorY, TellusUi.MUTED, false);
               cursorY += 10;
            }
            if (!section.sourceName().isBlank()) {
               graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.source", section.sourceName()), x, cursorY, TellusUi.MUTED, false);
               cursorY += 10;
            }
            if (!section.license().isBlank()) {
               graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.license", section.license()), x, cursorY, TellusUi.MUTED, false);
               cursorY += 10;
            }
            cursorY += 8;
         }
      }

      List<GeoVideo> displayVideos = this.displayVideos();
      if (!displayVideos.isEmpty()) {
         cursorY += 3;
         graphics.fill(x, cursorY, x + width, cursorY + 1, 0xFF35404D);
         cursorY += 10;
         graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.videos"), x, cursorY, 0xFFFFFFFF, false);
         cursorY += 14;
         cursorY = this.drawWrapped(graphics,
            Component.translatable("gui.tellus_minimap.encyclopedia.videos_experimental_note").getString(),
            x, cursorY, width, TellusUi.MUTED, 10, 4);
         cursorY += 4;
         int count = 0;
         for (GeoVideo video : displayVideos) {
            int boxH = 34;
            boolean visible = cursorY + boxH > clipTop && cursorY < clipBottom;
            boolean hovered = visible && mouseX >= x && mouseX < x + width && mouseY >= cursorY && mouseY < cursorY + boxH;
            graphics.fill(x, cursorY, x + width, cursorY + boxH, hovered ? 0xFF2B3541 : 0xFF222A33);
            graphics.renderOutline(x, cursorY, width, boxH, hovered ? 0xFF91A6BC : 0xFF4C5A69);
            boolean inGame = com.yucareux.tellusminimap.client.atlas.TellusVideoBackends.firstAvailable(video) != null;
            graphics.drawString(this.font, inGame ? "▶" : (!video.sourceUrl().isBlank() ? "↗" : "•"), x + 8, cursorY + 12, 0xFFE7EDF5, false);
            String title = video.title().isBlank() ? Component.translatable("gui.tellus_minimap.encyclopedia.video").getString() : video.title();
            graphics.drawString(this.font, this.font.plainSubstrByWidth(title, Math.max(20, width - 44)), x + 25, cursorY + 7, 0xFFF1F4F7, false);
            String meta = video.sourceName() + (video.language().isBlank() ? "" : " · " + video.language());
            graphics.drawString(this.font, this.font.plainSubstrByWidth(meta, Math.max(20, width - 44)), x + 25, cursorY + 19, 0xFF8FA0B2, false);
            if (visible) this.videoHitboxes.add(new VideoHitbox(x, cursorY, width, boxH, video));
            cursorY += boxH + 5;
            if (++count >= 4) break;
         }
      }

      if (!this.controller.article().sourceName().isBlank()) {
         cursorY += 5;
         Component source = Component.translatable("gui.tellus_minimap.encyclopedia.source", this.controller.article().sourceName());
         for (FormattedCharSequence line : this.splitCached(source, width)) {
            graphics.drawString(this.font, line, x, cursorY, 0xFF718096, false);
            cursorY += 10;
         }
      }
      graphics.disableScissor();
      return Math.max(1, cursorY - y + 8);
   }

   private List<GeoVideo> displayVideos() {
      return this.controller.media().videos();
   }

   private void renderLoadingSkeleton(GuiGraphics graphics, int panelX, int panelY, int panelW, int panelH) {
      int x = panelX + 18;
      int width = Math.max(60, panelW - 36);
      int y = panelY + 58;
      TellusUi.spinner(graphics, x + 5, y + 4, 3, TellusUi.ACCENT, 1.0F);
      graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.loading"), x + 16, y, TellusUi.SECONDARY, false);
      y += 24;
      TellusUi.skeletonBar(graphics, x, y, Math.max(48, width * 2 / 5), 9, 1.0F);
      y += 17;
      TellusUi.skeletonBar(graphics, x, y, Math.max(60, width * 4 / 5), 7, 1.0F);
      y += 14;
      TellusUi.skeletonBar(graphics, x, y, Math.max(60, width * 3 / 5), 7, 1.0F);
      y += 24;
      int lineWidth = Math.max(60, width - 12);
      int maxY = panelY + panelH - 28;
      for (int i = 0; i < 5 && y + 7 < maxY; i++) {
         int w = i == 4 ? lineWidth * 2 / 3 : lineWidth - (i % 2) * 36;
         TellusUi.skeletonBar(graphics, x, y, Math.max(40, w), 7, 0.92F);
         y += 13;
      }
   }

   private void renderPhotoCarousel(GuiGraphics graphics, int x, int y, int width, int height) {
      if (this.controller.media().photos().isEmpty() || this.photoCarousel.allFailed()) return;
      graphics.fill(x, y, x + width, y + height, TellusUi.SURFACE);
      this.photoCarousel.render(graphics, x, y, width, height, 1.0F);
   }

   private GeoPhoto currentPhoto() { return this.photoCarousel.currentPhoto(); }

   private static String photoCredit(GeoPhoto photo) {
      if (photo == null) return "";
      java.util.LinkedHashSet<String> parts = new java.util.LinkedHashSet<>();
      if (!photo.sourceName().isBlank()) parts.add(photo.sourceName());
      if (!photo.author().isBlank()) parts.add(photo.author());
      if (!photo.license().isBlank()) parts.add(photo.license());
      return String.join(" · ", parts);
   }

   private List<FormattedCharSequence> splitCached(Component component, int width) {
      String text = component == null ? "" : component.getString();
      WrapKey key = new WrapKey(text, Math.max(1, width));
      synchronized (this.wrapCache) {
         List<FormattedCharSequence> cached = this.wrapCache.get(key);
         if (cached != null) return cached;
         List<FormattedCharSequence> lines = List.copyOf(this.font.split(component == null ? Component.empty() : component, key.width()));
         this.wrapCache.put(key, lines);
         return lines;
      }
   }

   private int drawWrapped(GuiGraphics graphics, String text, int x, int y, int width, int color, int lineHeight, int maxLines) {
      if (text == null || text.isBlank()) return y;
      List<FormattedCharSequence> lines = this.splitCached(Component.literal(text), width);
      int count = Math.min(lines.size(), maxLines);
      for (int i = 0; i < count; i++) {
         graphics.drawString(this.font, lines.get(i), x, y, color, false);
         y += lineHeight;
      }
      return y;
   }

   private void updateSmoothScroll() {
      if (this.scrollbarDragging || ClientMapAnimationState.reducedMotion()) {
         this.visualScroll = this.scroll;
         this.lastScrollFrameNanos = System.nanoTime();
         return;
      }
      long now = System.nanoTime();
      if (this.lastScrollFrameNanos == 0L) {
         this.lastScrollFrameNanos = now;
         this.visualScroll = this.scroll;
         return;
      }
      float dt = Mth.clamp((now - this.lastScrollFrameNanos) / 1_000_000_000.0F, 0.0F, 0.05F);
      this.lastScrollFrameNanos = now;
      float blend = 1.0F - (float)Math.exp(-16.0F * dt);
      this.visualScroll += (this.scroll - this.visualScroll) * blend;
      if (Math.abs(this.scroll - this.visualScroll) < 0.05F) this.visualScroll = this.scroll;
   }

   private void renderScrollbar(GuiGraphics graphics, ScrollbarMetrics scrollbar) {
      if (this.maxScroll <= 0) return;
      int trackColor = this.scrollbarDragging ? 0x774E5C6B : 0x553E4A58;
      int thumbColor = this.scrollbarDragging ? 0xFFC6D3E0 : 0xFF9AA7B5;
      graphics.fill(scrollbar.x(), scrollbar.top(), scrollbar.x() + 3, scrollbar.bottom(), trackColor);
      graphics.fill(scrollbar.x(), scrollbar.thumbY(), scrollbar.x() + 3, scrollbar.thumbY() + scrollbar.thumbHeight(), thumbColor);
   }

   private int contentTop(int panelY) {
      return panelY + 42;
   }

   private ScrollbarMetrics scrollbarMetrics() {
      int panelW = Math.max(80, Math.min(720, this.width - 24));
      int panelX = Math.max(4, (this.width - panelW) / 2);
      int panelY = 12;
      int panelH = Math.max(90, this.height - 52);
      int top = this.contentTop(panelY);
      int bottom = panelY + panelH - 8;
      int height = Math.max(1, bottom - top);
      int thumbHeight = this.maxScroll <= 0 ? height : Math.max(18, (int)(height * (height / (float)(height + this.maxScroll))));
      thumbHeight = Math.min(height, thumbHeight);
      int travel = Math.max(0, height - thumbHeight);
      int thumbY = this.maxScroll <= 0 ? top : top + Math.round(travel * (this.visualScroll / (float)this.maxScroll));
      return new ScrollbarMetrics(panelX + panelW - 7, top, bottom, thumbY, thumbHeight, travel);
   }

   private void setScrollFromThumb(double thumbTop, ScrollbarMetrics scrollbar) {
      if (this.maxScroll <= 0) {
         this.scroll = 0;
         this.visualScroll = 0.0F;
         return;
      }
      double clampedTop = Math.max(scrollbar.top(), Math.min(scrollbar.top() + scrollbar.travel(), thumbTop));
      double fraction = scrollbar.travel() <= 0 ? 0.0 : (clampedTop - scrollbar.top()) / scrollbar.travel();
      this.scroll = Mth.clamp((int)Math.round(fraction * this.maxScroll), 0, this.maxScroll);
      this.visualScroll = this.scroll;
      if (this.scroll > 48) this.controller.requestExpansionIfNeeded();
      if (this.scroll > 180) this.controller.requestVideosIfNeeded();
   }

   @Override
   public void removed() {
      this.scrollbarDragging = false;
      // A lightbox/video screen is a child view of this encyclopedia session. Keep the decoded
      // photo texture alive while that child is open so returning does not flash an empty image pane.
      if (!this.preservePhotoSessionOnRemove) this.photoCarousel.setPhotos(List.of());
      if (!this.preservePhotoSessionOnRemove) this.controller.close();
      super.removed();
   }

   @Override
   public void onClose() {
      this.preservePhotoSessionOnRemove = false;
      this.photoCarousel.setPhotos(List.of());
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }

   private record PhotoHitbox(int x, int y, int width, int height, int imageY, int imageHeight) {
      boolean contains(double mouseX, double mouseY) { return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height; }
      boolean previous(double mouseX, double mouseY) {
         int top = this.imageY + this.imageHeight / 2 - 18;
         return mouseX >= this.x && mouseX < this.x + 42 && mouseY >= top && mouseY < top + 36;
      }
      boolean next(double mouseX, double mouseY) {
         int top = this.imageY + this.imageHeight / 2 - 18;
         return mouseX >= this.x + this.width - 42 && mouseX < this.x + this.width && mouseY >= top && mouseY < top + 36;
      }
   }
   private record VideoHitbox(int x, int y, int width, int height, GeoVideo video) {
      boolean contains(double mouseX, double mouseY) { return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height; }
   }
   private record ScrollbarMetrics(int x, int top, int bottom, int thumbY, int thumbHeight, int travel) {
      boolean containsTrack(double mouseX, double mouseY) {
         return mouseX >= this.x - 5 && mouseX <= this.x + 7 && mouseY >= this.top && mouseY < this.bottom;
      }
      boolean containsThumb(double mouseX, double mouseY) {
         return mouseX >= this.x - 5 && mouseX <= this.x + 7 && mouseY >= this.thumbY && mouseY < this.thumbY + this.thumbHeight;
      }
   }
   private record WrapKey(String text, int width) {}

}
