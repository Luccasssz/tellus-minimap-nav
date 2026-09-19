package com.yucareux.tellusminimap.client.atlas.ui;

import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.client.atlas.GeoSubtitleService;
import com.yucareux.tellusminimap.client.atlas.GeoVideo;
import com.yucareux.tellusminimap.client.atlas.RemoteImageTexture;
import com.yucareux.tellusminimap.client.atlas.TellusVideoBackend;
import com.yucareux.tellusminimap.client.atlas.TellusVideoBackends;
import java.net.URI;
import java.util.Locale;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.Util;

/**
 * Full-encyclopedia-only in-game video surface.
 *
 * <p>Opening the screen never starts the video. If a separately installed runtime implements
 * {@link TellusVideoBackend}, pressing Play starts it inside this screen. With no runtime the user
 * still gets source/thumbnail/subtitle metadata and a clear non-fatal diagnostic.</p>
 */
public final class GeoVideoPlayerScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private final Screen parent;
   private final GeoVideo video;
   private final String requestedLanguage;
   private RemoteImageTexture thumbnail;
   private TellusVideoBackend backend;
   private TellusVideoBackend.Session session;
   private Button playPause;
   private Button subtitles;
   private String subtitleLanguage = "";
   private boolean openAttempted;
   private Component runtimeError = Component.empty();

   public GeoVideoPlayerScreen(Screen parent, GeoVideo video) {
      super(Component.translatable("gui.tellus_minimap.encyclopedia.video"));
      this.parent = parent;
      this.requestedLanguage = languageCode();
      this.video = GeoSubtitleService.withAutoTranslation(video, this.requestedLanguage);
      if (this.video != null && !this.video.thumbnailUrls().isEmpty()) {
         this.thumbnail = new RemoteImageTexture(this.video.thumbnailUrls());
      }
   }

   @Override
   protected void init() {
      this.clearWidgets();
      this.openBackendMetadataOnly();
      int controlsY = Math.max(4, this.height - 31);
      int margin = Math.min(12, Math.max(4, this.width / 40));
      int gap = 4;
      int available = Math.max(3, this.width - margin * 2 - gap * 2);
      int backWidth;
      int playWidth;
      int subtitleWidth;
      if (this.width < 430) {
         backWidth = available / 3;
         playWidth = available / 3;
         subtitleWidth = available - backWidth - playWidth;
      } else {
         backWidth = 86;
         subtitleWidth = 154;
         playWidth = Math.min(144, Math.max(86, available - backWidth - subtitleWidth));
         int used = backWidth + playWidth + subtitleWidth;
         margin += Math.max(0, (available - used) / 2);
      }
      int backX = margin;
      int playX = backX + backWidth + gap;
      int subtitleX = playX + playWidth + gap;
      this.addRenderableWidget(TellusButton.ghost(backX, controlsY, backWidth, 20, Component.translatable("gui.tellus_minimap.back"), b -> this.onClose()));
      this.playPause = this.addRenderableWidget(TellusButton.primary(playX, controlsY, playWidth, 20, this.playLabel(), b -> this.togglePlayback()));
      this.playPause.active = this.video != null && (this.session != null || this.hasExternalSource());
      this.subtitles = this.addRenderableWidget(TellusButton.surface(subtitleX, controlsY, subtitleWidth, 20, this.subtitleLabel(), b -> this.cycleSubtitle()));
      this.subtitles.active = this.video != null && !this.video.subtitles().isEmpty();
      if (this.video != null) this.subtitleLanguage = preferredSubtitle(this.video, this.requestedLanguage);
   }

   private void openBackendMetadataOnly() {
      if (this.openAttempted || this.video == null || !this.video.playable()) return;
      this.openAttempted = true;
      this.backend = TellusVideoBackends.firstAvailable(this.video);
      if (this.backend == null) return;
      try {
         this.session = this.backend.open(this.video, this.subtitleLanguage);
      } catch (Exception error) {
         this.runtimeError = Component.literal(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
         TellusMinimap.LOGGER.warn("Unable to initialize video runtime {}", this.backend.id(), error);
         this.session = null;
      }
   }

   private void togglePlayback() {
      if (this.session == null) {
         this.openBackendMetadataOnly();
         if (this.session == null) {
            if (this.hasExternalSource()) this.openExternalSource();
            return;
         }
      }
      try {
         if (this.session.playing()) {
            this.session.pause();
         } else {
            // Defer concrete subtitle URL selection until the user explicitly presses Play.
            // A backend is therefore free to fetch/prepare the selected subtitle here without
            // violating the encyclopedia's no-autoplay/no-background-video-transfer contract.
            this.session.setSubtitleTrack(this.selectedSubtitleTrack());
            this.session.play();
         }
      } catch (RuntimeException error) {
         this.runtimeError = Component.literal(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
         TellusMinimap.LOGGER.warn("In-game video playback failed", error);
      }
      if (this.playPause != null) this.playPause.setMessage(this.playLabel());
   }

   private void cycleSubtitle() {
      if (this.video == null || this.video.subtitles().isEmpty()) return;
      int current = -1;
      for (int i = 0; i < this.video.subtitles().size(); i++) {
         if (sameLanguage(this.video.subtitles().get(i).language(), this.subtitleLanguage)) { current = i; break; }
      }
      if (current < 0 && !this.subtitleLanguage.isBlank()) this.subtitleLanguage = "";
      else if (current + 1 >= this.video.subtitles().size()) this.subtitleLanguage = "";
      else this.subtitleLanguage = this.video.subtitles().get(current + 1).language();
      if (this.session != null && this.session.playing()) this.session.setSubtitleTrack(this.selectedSubtitleTrack());
      if (this.subtitles != null) this.subtitles.setMessage(this.subtitleLabel());
   }

   private Component playLabel() {
      if (this.video != null && this.session == null && this.hasExternalSource()) {
         return Component.translatable("gui.tellus_minimap.encyclopedia.video.open_source");
      }
      return Component.translatable(this.session != null && this.session.playing()
         ? "gui.tellus_minimap.encyclopedia.video.pause"
         : "gui.tellus_minimap.encyclopedia.video.play");
   }

   private boolean hasExternalSource() {
      if (this.video == null || this.video.sourceUrl().isBlank()) return false;
      try {
         URI uri = URI.create(this.video.sourceUrl());
         return "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
      } catch (RuntimeException invalid) {
         return false;
      }
   }

   private void openExternalSource() {
      if (!this.hasExternalSource()) return;
      try {
         Util.getPlatform().openUri(URI.create(this.video.sourceUrl()));
      } catch (RuntimeException error) {
         this.runtimeError = Component.translatable("gui.tellus_minimap.encyclopedia.video.open_failed");
      }
   }

   private Component subtitleLabel() {
      if (this.subtitleLanguage.isBlank()) return Component.translatable("gui.tellus_minimap.encyclopedia.video.subtitles_off");
      for (GeoVideo.SubtitleTrack track : this.video.subtitles()) {
         if (sameLanguage(track.language(), this.subtitleLanguage)) {
            String label = track.label().isBlank() ? track.language() : track.label();
            return track.translated()
               ? Component.translatable("gui.tellus_minimap.encyclopedia.video.subtitles_auto", label)
               : Component.translatable("gui.tellus_minimap.encyclopedia.video.subtitles", label);
         }
      }
      return Component.translatable("gui.tellus_minimap.encyclopedia.video.subtitles", this.subtitleLanguage);
   }

   @Override
   public void tick() {
      super.tick();
      if (this.session != null) {
         try { this.session.tick(); }
         catch (RuntimeException error) {
            this.runtimeError = Component.literal(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
         }
         if (this.playPause != null) this.playPause.setMessage(this.playLabel());
      }
   }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, partialTick);
      boolean compactHeight = this.height < 230;
      int panelMargin = compactHeight ? 6 : 12;
      int panelW = Math.max(80, Math.min(480, this.width - panelMargin * 2));
      int panelX = Math.max(panelMargin, this.width / 2 - panelW / 2);
      int panelY = compactHeight ? 6 : 14;
      int panelBottom = Math.max(panelY + 48, this.height - 42);
      TellusUi.elevatedCard(graphics, panelX, panelY, panelW, Math.max(1, panelBottom - panelY), TellusUi.PANEL_GLASS, 1.0F);

      String title = this.video == null || this.video.title().isBlank()
         ? Component.translatable("gui.tellus_minimap.encyclopedia.video").getString() : this.video.title();
      graphics.drawString(this.font, this.font.plainSubstrByWidth(title, panelW - 28), panelX + 14, panelY + 12, TellusUi.TEXT, false);

      int videoX = panelX + 14;
      int videoY = panelY + 31;
      int videoW = panelW - 28;
      int infoReserve = compactHeight ? 26 : 100;
      int availableVideoHeight = Math.max(24, panelBottom - videoY - infoReserve);
      int videoH = Math.max(24, Math.min(videoW * 9 / 16, availableVideoHeight));
      graphics.fill(videoX, videoY, videoX + videoW, videoY + videoH, 0xFF20262D);
      boolean frame = false;
      if (this.session != null) {
         try { frame = this.session.render(graphics, videoX, videoY, videoW, videoH, partialTick); }
         catch (RuntimeException error) { this.runtimeError = Component.literal(error.getClass().getSimpleName()); }
      }
      if (!frame) this.renderThumbnail(graphics, videoX, videoY, videoW, videoH);

      if (this.video != null && !this.video.playable() && this.hasExternalSource()) {
         graphics.drawCenteredString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.video.external_source"),
            videoX + videoW / 2, videoY + videoH / 2 - 4, 0xFFE0E6ED);
      } else if (this.session == null && this.backend == null) {
         graphics.drawCenteredString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.video_runtime_missing"),
            videoX + videoW / 2, videoY + videoH / 2 - 4, 0xFFE0E6ED);
      } else if (!this.runtimeError.getString().isBlank()) {
         graphics.drawCenteredString(this.font, this.runtimeError, videoX + videoW / 2, videoY + videoH / 2 - 4, 0xFFFFB4A8);
      } else if (this.session != null && !this.session.status().getString().isBlank()) {
         graphics.drawCenteredString(this.font, this.session.status(), videoX + videoW / 2, videoY + videoH - 14, 0xFFD0D8E2);
      }

      if (this.session != null) {
         Component subtitle = this.session.subtitle();
         if (subtitle != null && !subtitle.getString().isBlank()) {
            int maxW = Math.max(40, videoW - 32);
            var lines = this.font.split(subtitle, maxW);
            int sy = videoY + videoH - 22 - Math.max(0, lines.size() - 1) * 10;
            for (var line : lines) {
               int lw = this.font.width(line);
               graphics.fill(videoX + (videoW - lw) / 2 - 4, sy - 2, videoX + (videoW + lw) / 2 + 4, sy + 10, 0xB0000000);
               graphics.drawString(this.font, line, videoX + (videoW - lw) / 2, sy, 0xFFFFFFFF, false);
               sy += 10;
            }
         }
      }

      int infoY = videoY + videoH + 10;
      if (this.video != null) {
         String meta = this.video.sourceName() + (this.video.language().isBlank() ? "" : " · " + this.video.language());
         graphics.drawString(this.font, this.font.plainSubstrByWidth(meta, videoW), videoX, infoY, 0xFF9AA7B5, false);
         infoY += 12;
      }
      if (!compactHeight) {
         if (this.session != null) {
            long duration = this.session.durationMillis() > 0 ? this.session.durationMillis() : (this.video == null ? 0 : this.video.durationMillis());
            String progress = formatTime(this.session.positionMillis()) + (duration > 0 ? " / " + formatTime(duration) : "");
            graphics.drawString(this.font, progress, videoX, infoY, 0xFFC9D1DB, false);
         } else {
            graphics.drawString(this.font, Component.translatable("gui.tellus_minimap.encyclopedia.video.not_auto"), videoX, infoY, 0xFF8392A3, false);
         }
         infoY += 12;
         var noticeLines = this.font.split(Component.translatable("gui.tellus_minimap.encyclopedia.video.experimental_note"), videoW);
         for (int i = 0; i < Math.min(2, noticeLines.size()); i++) {
            graphics.drawString(this.font, noticeLines.get(i), videoX, infoY, 0xFFE0B36A, false);
            infoY += 10;
         }
      }
      super.render(graphics, mouseX, mouseY, partialTick);
   }

   private void renderThumbnail(GuiGraphics graphics, int x, int y, int width, int height) {
      if (this.thumbnail == null) return;
      ResourceLocation location = this.thumbnail.location();
      if (location == null) return;
      int sw = Math.max(1, this.thumbnail.width()), sh = Math.max(1, this.thumbnail.height());
      float fit = Math.min(width / (float)sw, height / (float)sh);
      int dw = Math.max(1, Math.round(sw * fit)), dh = Math.max(1, Math.round(sh * fit));
      graphics.blit(location, x + (width - dw) / 2, y + (height - dh) / 2, 0, 0.0F, 0.0F, dw, dh, sw, sh);
   }

   @Override
   public void removed() {
      if (this.session != null) {
         try { this.session.close(); } catch (RuntimeException ignored) {}
         this.session = null;
      }
      if (this.thumbnail != null) {
         this.thumbnail.close();
         this.thumbnail = null;
      }
      super.removed();
   }

   @Override
   public void onClose() {
      Minecraft minecraft = this.minecraft;
      if (minecraft != null) minecraft.setScreen(this.parent);
   }

   private GeoVideo.SubtitleTrack selectedSubtitleTrack() {
      if (this.video == null || this.subtitleLanguage.isBlank()) return null;
      for (GeoVideo.SubtitleTrack track : this.video.subtitles()) {
         if (sameLanguage(track.language(), this.subtitleLanguage)) return track;
      }
      return null;
   }

   private static String preferredSubtitle(GeoVideo video, String language) {
      String base = baseLanguage(language);
      for (GeoVideo.SubtitleTrack track : video.subtitles()) if (normalizeLanguage(track.language()).equals(normalizeLanguage(language))) return track.language();
      for (GeoVideo.SubtitleTrack track : video.subtitles()) if (baseLanguage(track.language()).equals(base)) return track.language();
      return "";
   }
   private static boolean sameLanguage(String a, String b) { return normalizeLanguage(a).equals(normalizeLanguage(b)); }
   private static String normalizeLanguage(String value) { return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replace('_', '-'); }
   private static String baseLanguage(String value) { String v = normalizeLanguage(value); int i = v.indexOf('-'); return i < 0 ? v : v.substring(0, i); }
   private static String languageCode() {
      try { String value = Minecraft.getInstance().getLanguageManager().getSelected(); if (value != null && !value.isBlank()) return value.replace('_', '-'); }
      catch (RuntimeException ignored) {}
      return Locale.getDefault().toLanguageTag();
   }
   private static String formatTime(long millis) {
      long total = Math.max(0L, millis) / 1000L;
      long hours = total / 3600L, minutes = (total % 3600L) / 60L, seconds = total % 60L;
      return hours > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
         : String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
   }
}
