package com.yucareux.tellusminimap.client.atlas.ui;

import com.yucareux.tellusminimap.client.ui.DistanceFormatter;

import com.yucareux.tellusminimap.client.atlas.ClientAtlasState;
import com.yucareux.tellusminimap.client.config.KnowledgePolicy;
import com.yucareux.tellusminimap.client.atlas.GeoArticle;
import com.yucareux.tellusminimap.client.atlas.GeoAdminLevel;
import com.yucareux.tellusminimap.client.atlas.GeoKnowledgeService;
import com.yucareux.tellusminimap.client.atlas.GeoMediaService;
import com.yucareux.tellusminimap.client.atlas.GeoMediaSet;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import com.yucareux.tellusminimap.client.ui.TellusMotion;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.client.minimap.ClientMapNavigationState;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Compact marker encyclopedia card with the same region-aware media pipeline as the full page. */
public final class MapKnowledgeCard implements AutoCloseable {
   private static final long TARGET_STABLE_NANOS = 300_000_000L;
   private static final int RICH_WIDTH = 158;
   private static final int TEXT_ONLY_WIDTH = 146;
   private static final int MIN_WIDTH = 118;
   private static final int RICH_HEIGHT = 92;
   private static final int TEXT_ONLY_HEIGHT = 48;
   private static final int IMAGE_HEIGHT = 54;
   private static final int GAP = 8;

   private ClientMapNavigationState.GeoMarker target;
   private KnowledgePolicy policy;
   private GeoAdminLevel adminLevel;
   private CompletableFuture<Optional<GeoArticle>> request;
   private CompletableFuture<Optional<GeoArticle>> upgradeRequest;
   private CompletableFuture<GeoMediaSet> mediaRequest;
   private long upgradeGeneration = -1L;
   private ClientMapNavigationState.GeoMarker upgradeTarget;
   private KnowledgePolicy upgradePolicy;
   private GeoAdminLevel upgradeAdminLevel;
   private long mediaGeneration = -1L;
   private ClientMapNavigationState.GeoMarker mediaTarget;
   private String mediaArticleId = "";
   private GeoArticle article;
   private GeoMediaSet media = GeoMediaSet.EMPTY;
   private final PhotoCarousel carousel = new PhotoCarousel(384, true);
   private boolean resolved;
   private boolean upgradeResolved;
   private boolean richUpgradeApplied;
   private boolean mediaResolved;
   private boolean enrichedMediaStarted;
   private float visibility;
   private long lastFrameNanos;
   private int cardX;
   private int cardY;
   private int cardWidth = RICH_WIDTH;
   private int cardHeight = TEXT_ONLY_HEIGHT;
   private boolean cardVisible;
   private long targetChangedAtNanos;
   private long generation;

   public void extractRenderState(GuiGraphicsExtractor graphics, ClientMapNavigationState.GeoMarker nextTarget, int markerX, int markerY,
      int mapLeft, int mapTop, int mapRight, int mapBottom, int mouseX, int mouseY) {
      if (nextTarget == null) { this.close(); return; }
      this.ensureTarget(nextTarget);
      this.startLookupWhenStable();
      this.collectResults();

      float dt = this.frameSeconds();
      if (ClientMapAnimationState.reducedMotion()) this.visibility = 1.0F;
      else this.visibility = TellusMotion.chase(this.visibility, 1.0F, 10.0F, dt);
      if (this.visibility <= 0.01F) { this.cardVisible = false; return; }

      boolean placeInfo = this.article != null && this.article.isPlaceInfo();
      boolean mediaPane = this.article != null && !placeInfo && (!this.mediaResolved || this.carousel.hasPhotos());
      int desiredWidth = mediaPane ? RICH_WIDTH : TEXT_ONLY_WIDTH;
      int height = mediaPane ? RICH_HEIGHT : TEXT_ONLY_HEIGHT;
      int availableWidth = Math.max(1, mapRight - mapLeft), availableHeight = Math.max(1, mapBottom - mapTop);
      int width = Math.min(desiredWidth, Math.max(0, availableWidth - 12));
      if (width < MIN_WIDTH || availableHeight < height + 8) { this.cardVisible = false; return; }
      int x = markerX + GAP;
      if (x + width > mapRight - 3) x = markerX - width - GAP;
      x = Mth.clamp(x, mapLeft + 3, Math.max(mapLeft + 3, mapRight - width - 3));
      int y = Mth.clamp(markerY - height / 2, mapTop + 3, Math.max(mapTop + 3, mapBottom - height - 3));
      this.cardX = x; this.cardY = y; this.cardWidth = width; this.cardHeight = height; this.cardVisible = true;

      float alpha = Mth.clamp(this.visibility, 0.0F, 1.0F);
      boolean hovered = this.contains(mouseX, mouseY);
      int panel = withAlpha(0x10151B, Math.round(242F * alpha));
      int border = withAlpha(hovered ? 0xC7D5E5 : 0x79889A, Math.round(245F * alpha));
      int shadow = withAlpha(0x000000, Math.round(84F * alpha));
      int text = withAlpha(0xF6F8FB, Math.round(255F * alpha));
      int secondary = withAlpha(placeInfo ? 0xE0B36A : 0xB9C4D1, Math.round(255F * alpha));
      TellusUi.elevatedCard(graphics, x, y, width, height, panel, alpha);
      if (hovered) graphics.outline(x, y, width, height, border);

      int titleY;
      int summaryY;
      if (mediaPane) {
         int imageX = x + 3, imageY = y + 3, imageW = width - 6;
         graphics.fill(imageX, imageY, imageX + imageW, imageY + IMAGE_HEIGHT, withAlpha(0x232B34, Math.round(255F * alpha)));
         boolean imageDrawn = this.carousel.extractRenderState(graphics, imageX, imageY, imageW, IMAGE_HEIGHT, alpha);
         if (!imageDrawn) {
            if (!this.mediaResolved || this.carousel.hasPhotos()) {
               TellusUi.skeletonBar(graphics, imageX + 5, imageY + 6, Math.max(16, imageW - 10), IMAGE_HEIGHT - 12, alpha);
            } else {
               Component placeholder = Component.translatable("gui.tellus_minimap.encyclopedia.image_unavailable");
               graphics.centeredText(Minecraft.getInstance().font, placeholder, x + width / 2, imageY + IMAGE_HEIGHT / 2 - 4, secondary);
            }
         }
         titleY = y + 63;
         summaryY = y + 77;
      } else {
         titleY = y + 9;
         summaryY = y + 25;
      }

      String title, summary;
      if (this.article != null) {
         title = trimToWidth(this.article.title(), width - 10);
         String raw = this.article.description().isBlank() ? this.article.summary() : this.article.description();
         if (placeInfo) {
            String badge = Component.translatable("gui.tellus_minimap.encyclopedia.place_info_badge").getString();
            if (raw.isBlank()) raw = badge;
            else if (!raw.contains(badge)) raw = badge + " · " + raw;
         }
         if (Double.isFinite(this.article.matchDistanceMeters()) && this.article.matchDistanceMeters() > 2500.0) {
            String nearby = Component.translatable("gui.tellus_minimap.encyclopedia.nearby", DistanceFormatter.format(this.article.matchDistanceMeters())).getString();
            raw = nearby + (raw.isBlank() ? "" : " · " + raw);
         }
         summary = trimToWidth(raw, width - 10);
      } else {
         String targetTitle = this.target == null ? "" : cleanCardText(this.target.preferredTitle());
         title = trimToWidth(targetTitle.isBlank()
            ? Component.translatable("gui.tellus_minimap.encyclopedia").getString() : targetTitle, width - 10);
         summary = trimToWidth(Component.translatable(this.articleLookupSettled()
            ? "gui.tellus_minimap.encyclopedia.unavailable" : "gui.tellus_minimap.encyclopedia.card.loading").getString(), width - 10);
      }
      Minecraft minecraft = Minecraft.getInstance();
      graphics.text(minecraft.font, title, x + 5, titleY, text, false);
      graphics.text(minecraft.font, summary, x + 5, summaryY, secondary, false);
   }

   /** Temporarily hide the card while retaining its target, result and in-flight requests. */
   public void hide() {
      this.cardVisible = false;
   }
   /** Compact cards follow the shared admin scope but intentionally do not expose scope controls. */
   public boolean handleLevelControlClick(double mouseX, double mouseY, int button) { return false; }
   public boolean mouseClicked(double mouseX, double mouseY, int button) { return button == 0 && this.cardVisible && this.contains(mouseX, mouseY); }
   public GeoArticle article() { return this.policy == ClientAtlasState.knowledgePolicy() ? this.article : null; }
   /** Returns an initial article only when it belongs to the exact marker being opened. */
   public GeoArticle articleFor(ClientMapNavigationState.GeoMarker expectedTarget) {
      return expectedTarget != null && this.target != null && sameTarget(this.target, expectedTarget)
         && this.policy == ClientAtlasState.knowledgePolicy() ? this.article : null;
   }
   public GeoMediaSet media() { return this.policy == ClientAtlasState.knowledgePolicy() ? this.media : GeoMediaSet.EMPTY; }

   private boolean contains(double mouseX, double mouseY) {
      return this.cardVisible && mouseX >= this.cardX && mouseX < this.cardX + this.cardWidth
         && mouseY >= this.cardY && mouseY < this.cardY + this.cardHeight;
   }

   private void ensureTarget(ClientMapNavigationState.GeoMarker nextTarget) { this.ensureTarget(nextTarget, false); }

   private void ensureTarget(ClientMapNavigationState.GeoMarker nextTarget, boolean force) {
      KnowledgePolicy nextPolicy = ClientAtlasState.knowledgePolicy();
      GeoAdminLevel nextLevel = ClientAtlasState.adminLevel();
      if (!force && this.target != null && sameTarget(this.target, nextTarget) && this.policy == nextPolicy && this.adminLevel == nextLevel) return;
      this.reset(false);
      this.target = nextTarget; this.policy = nextPolicy; this.adminLevel = nextLevel;
      this.targetChangedAtNanos = System.nanoTime();
   }

   private void startLookupWhenStable() {
      if (this.target == null || this.request != null || this.resolved
         || System.nanoTime() - this.targetChangedAtNanos < TARGET_STABLE_NANOS) return;
      ClientMapNavigationState.GeoMarker requestedTarget = this.target;
      KnowledgePolicy requestedPolicy = this.policy;
      GeoAdminLevel requestedLevel = this.adminLevel;
      long token = this.generation;
      CompletableFuture<Optional<GeoArticle>> lookup = GeoKnowledgeService.get().lookupWithFallback(
         requestedTarget.latitude(), requestedTarget.longitude(), requestedTarget.preferredTitle(), requestedLevel
      );
      this.request = lookup.thenApply(value -> token == this.generation && this.target != null
         && sameTarget(requestedTarget, this.target) && requestedPolicy == this.policy && requestedLevel == this.adminLevel
         ? value : Optional.empty());
      this.upgradeGeneration = token;
      this.upgradeTarget = requestedTarget;
      this.upgradePolicy = requestedPolicy;
      this.upgradeAdminLevel = requestedLevel;
      this.upgradeRequest = GeoKnowledgeService.get().lookupRichUpgrade(
         requestedTarget.latitude(), requestedTarget.longitude(), requestedTarget.preferredTitle(), requestedLevel
      );
   }

   private void collectResults() {
      if (!this.resolved && this.request != null && this.request.isDone()) {
         this.resolved = true;
         GeoArticle resolvedArticle = null;
         try { resolvedArticle = this.request.join().orElse(null); } catch (RuntimeException ignored) {}
         // A verified rich result can win this race. Do not let a later empty or Place Information
         // latency result erase the better article that is already visible.
         if (!this.richUpgradeApplied && (this.article == null || this.article.isPlaceInfo()
             || (resolvedArticle != null && !resolvedArticle.isPlaceInfo()))) {
            this.applyArticle(resolvedArticle);
         }
      }
      if (this.upgradeRequest != null && this.upgradeRequest.isDone()) {
         GeoArticle upgraded = null;
         try { upgraded = this.upgradeRequest.join().orElse(null); } catch (RuntimeException ignored) {}
         this.upgradeRequest = null;
         this.upgradeResolved = true;
         boolean currentUpgrade = this.upgradeGeneration == this.generation && this.target != null
            && this.upgradeTarget != null && sameTarget(this.upgradeTarget, this.target)
            && this.upgradePolicy == this.policy && this.upgradeAdminLevel == this.adminLevel;
         this.clearUpgradeIdentity();
         if (currentUpgrade && upgraded != null && !upgraded.isPlaceInfo()) {
            this.richUpgradeApplied = true;
            if (!java.util.Objects.equals(this.article, upgraded)) this.applyArticle(upgraded);
         }
      }
      if (this.mediaRequest != null && this.mediaRequest.isDone()) {
         GeoMediaSet loaded = GeoMediaSet.EMPTY;
         try {
            loaded = this.mediaRequest.join();
         } catch (RuntimeException ignored) {}
         this.mediaRequest = null;
         boolean currentMedia = this.mediaGeneration == this.generation && this.target != null
            && this.mediaTarget != null && sameTarget(this.mediaTarget, this.target)
            && this.article != null && java.util.Objects.equals(this.mediaArticleId, this.article.id());
         this.clearMediaIdentity();
         if (currentMedia) {
            this.media = GeoMediaService.merge(this.media, loaded);
            this.carousel.setPhotos(this.media.photos());
            this.mediaResolved = true;
         }
      }
   }

   private void applyArticle(GeoArticle next) {
      this.article = next;
      this.mediaRequest = null;
      this.clearMediaIdentity();
      this.media = GeoMediaSet.EMPTY;
      this.carousel.setPhotos(java.util.List.of());
      this.mediaResolved = false;
      this.enrichedMediaStarted = false;
      if (this.article != null && !this.article.isPlaceInfo()) {
         GeoMediaSet seeded = GeoMediaService.get().seedFromArticle(this.article);
         this.media = GeoMediaService.merge(this.media, seeded);
         this.carousel.setPhotos(this.media.photos());
      }
      this.startEnrichedMedia();
   }

   private boolean articleLookupSettled() {
      return this.resolved && this.upgradeResolved;
   }

   private void startEnrichedMedia() {
      if (this.target == null || this.enrichedMediaStarted) return;
      if (this.article == null || this.article.isPlaceInfo()) {
         this.enrichedMediaStarted = true;
         this.mediaResolved = true;
         return;
      }
      this.enrichedMediaStarted = true;
      this.mediaResolved = false;
      this.mediaGeneration = this.generation;
      this.mediaTarget = this.target;
      this.mediaArticleId = this.article.id();
      this.mediaRequest = GeoMediaService.get().lookup(this.target.latitude(), this.target.longitude(), this.article, false);
   }

   private void clearUpgradeIdentity() {
      this.upgradeGeneration = -1L;
      this.upgradeTarget = null;
      this.upgradePolicy = null;
      this.upgradeAdminLevel = null;
   }

   private void clearMediaIdentity() {
      this.mediaGeneration = -1L;
      this.mediaTarget = null;
      this.mediaArticleId = "";
   }

   private float frameSeconds() {
      long now = System.nanoTime();
      float seconds = this.lastFrameNanos == 0L ? 1F/60F : (float)((now - this.lastFrameNanos) / 1_000_000_000.0);
      this.lastFrameNanos = now; return Mth.clamp(seconds, 1F/240F, 0.10F);
   }
   private static boolean sameTarget(ClientMapNavigationState.GeoMarker a, ClientMapNavigationState.GeoMarker b) {
      return Math.abs(a.latitude()-b.latitude()) < 0.000001
         && Math.abs(a.longitude()-b.longitude()) < 0.000001
         && a.kind() == b.kind()
         && java.util.Objects.equals(a.preferredTitle(), b.preferredTitle());
   }
   private static String cleanCardText(String text) {
      if (text == null || text.isBlank()) return "";
      return text.replaceAll("(?i)§[0-9A-FK-ORX]", "")
         .replaceAll("[\\p{Cc}\\p{Cf}&&[^\\t\\n\\r]]", " ")
         .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
         .replaceAll("\\s+", " ").trim();
   }

   private static String trimToWidth(String text, int width) {
      if (text == null || text.isBlank()) return "";
      Minecraft minecraft = Minecraft.getInstance(); String clean = cleanCardText(text);
      if (minecraft.font.width(clean) <= width) return clean;
      String ellipsis = "…"; int body = Math.max(4, width - minecraft.font.width(ellipsis));
      return minecraft.font.plainSubstrByWidth(clean, body) + ellipsis;
   }
   private static int withAlpha(int rgb, int alpha) { return (Mth.clamp(alpha,0,255)<<24) | (rgb & 0x00FFFFFF); }

   private void reset(boolean clearTarget) {
      this.generation++;
      this.request = null; this.upgradeRequest = null; this.mediaRequest = null; this.article = null; this.media = GeoMediaSet.EMPTY;
      this.clearUpgradeIdentity(); this.clearMediaIdentity();
      this.carousel.setPhotos(java.util.List.of());
      this.resolved = false; this.upgradeResolved = false; this.richUpgradeApplied = false;
      this.mediaResolved = false; this.enrichedMediaStarted = false;
      this.visibility = 0F; this.cardVisible = false; this.cardWidth = RICH_WIDTH; this.cardHeight = TEXT_ONLY_HEIGHT; this.lastFrameNanos = 0L;
      if (clearTarget) { this.target = null; this.policy = null; this.adminLevel = null; this.targetChangedAtNanos = 0L; }
   }

   @Override public void close() { this.reset(true); }
}
