package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.atlas.AtlasSession;
import com.yucareux.tellusminimap.client.compat.ClientScreenCompat;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.security.CredentialStore;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import java.net.URI;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Responsive expert editor for raw encyclopedia/gateway endpoints. */
public final class KnowledgeExpertSettingsScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

   private static final String ATLAS_TOKEN = "tellusminimap.atlas.token";

   private final Screen parent;
   private Page page = Page.PROVIDERS;
   /** The page represented by the currently mounted EditBoxes; kept separate during tab switches/resizes. */
   private Page fieldPage;
   private EditBox firstField;
   private EditBox secondField;
   private EditBox thirdField;
   private int panelX, panelY, panelWidth, panelHeight, contentTop, footerY, controlHeight;
   private boolean compact;
   private Component saveError;
   private boolean draftsLoaded;
   private String baiduEndpointDraft;
   private String wikimediaDraft;
   private String atlasRegionalDraft;
   private String atlasGlobalDraft;
   private String atlasTokenDraft = "";

   public KnowledgeExpertSettingsScreen(Screen parent) {
      super(Component.translatable("gui.tellus_minimap.knowledge_sources.expert_title"));
      this.parent = parent;
   }

   @Override
   protected void init() {
      this.captureDrafts();
      this.loadDrafts();
      this.clearWidgets();
      this.panelWidth = Math.min(620, Math.max(120, this.width - 8));
      this.panelHeight = Math.min(300, Math.max(108, this.height - 8));
      this.panelX = this.width / 2 - this.panelWidth / 2;
      this.panelY = this.height / 2 - this.panelHeight / 2;
      this.compact = this.panelHeight < 220 || this.panelWidth < 410;

      int x = this.panelX + 10;
      int w = this.panelWidth - 20;
      int headerY = this.panelY + (this.compact ? 20 : 27);
      int tabGap = 4;
      int tabW = Math.max(40, (w - tabGap) / 2);
      int tabH = this.compact ? 17 : 20;
      this.addRenderableWidget(new TellusButton(x, headerY, tabW, tabH,
         Component.translatable("gui.tellus_minimap.knowledge_sources.page_providers"), b -> this.switchPage(Page.PROVIDERS),
         this.page == Page.PROVIDERS ? TellusButton.Style.PRIMARY : TellusButton.Style.GHOST));
      this.addRenderableWidget(new TellusButton(x + tabW + tabGap, headerY, tabW, tabH,
         Component.translatable("gui.tellus_minimap.knowledge_sources.page_gateway"), b -> this.switchPage(Page.GATEWAY),
         this.page == Page.GATEWAY ? TellusButton.Style.PRIMARY : TellusButton.Style.GHOST));

      int footerH = this.compact ? 17 : 22;
      this.footerY = this.panelY + this.panelHeight - footerH - 5;
      this.contentTop = headerY + tabH + (this.compact ? 3 : 9);
      int contentBottom = this.footerY - (this.compact ? 3 : 7);
      int rows = 3;
      int available = Math.max(36, contentBottom - this.contentTop);
      int rowH = Math.max(12, available / rows);
      this.controlHeight = this.compact ? Math.max(12, Math.min(17, rowH - 1)) : Math.min(20, Math.max(16, rowH - 2));

      this.fieldPage = this.page;
      if (this.page == Page.PROVIDERS) {
         this.firstField = this.fieldForRow(0, rowH, this.baiduEndpointDraft,
            "gui.tellus_minimap.knowledge_sources.baidu_endpoint");
         this.secondField = this.fieldForRow(1, rowH, this.wikimediaDraft,
            "gui.tellus_minimap.knowledge_sources.wikimedia_base");
         int actionY = this.rowFieldY(2, rowH);
         this.addRenderableWidget(TellusButton.surface(this.fieldX(), actionY, this.fieldWidth(), this.controlHeight,
            Component.translatable("gui.tellus_minimap.knowledge_sources.baidu_credentials"), b -> {
               this.captureDrafts();
               if (this.minecraft != null) this.minecraft.setScreen(new BaiduBaikeKeyScreen(this));
            }));
      } else {
         this.firstField = this.fieldForRow(0, rowH, this.atlasTokenDraft,
            CredentialStore.source(ATLAS_TOKEN) == CredentialStore.Source.NONE
               ? "gui.tellus_minimap.knowledge_sources.atlas_token"
               : "gui.tellus_minimap.setup.replace_secret");
         this.firstField.active = !CredentialStore.systemOverride(ATLAS_TOKEN);
         this.secondField = this.fieldForRow(1, rowH, this.atlasRegionalDraft,
            "gui.tellus_minimap.knowledge_sources.atlas_regional");
         this.thirdField = this.fieldForRow(2, rowH, this.atlasGlobalDraft,
            "gui.tellus_minimap.knowledge_sources.atlas_global");
      }

      int gap = this.compact ? 3 : 6;
      int bw = Math.max(30, (w - gap * 2) / 3);
      this.addRenderableWidget(TellusButton.primary(x, this.footerY, bw, footerH,
         Component.translatable("gui.tellus_minimap.knowledge_sources.save"), b -> this.save()));
      this.addRenderableWidget(TellusButton.surface(x + bw + gap, this.footerY, bw, footerH,
         Component.translatable("gui.tellus_minimap.knowledge_sources.defaults"), b -> this.defaults()));
      this.addRenderableWidget(TellusButton.ghost(x + (bw + gap) * 2, this.footerY, bw, footerH,
         CommonComponents.GUI_CANCEL, b -> this.onClose()));
      if (this.firstField != null) this.setInitialFocus(this.firstField);
   }

   private EditBox fieldForRow(int row, int rowH, String value, String hintKey) {
      EditBox box = new EditBox(this.font, this.fieldX(), this.rowFieldY(row, rowH), this.fieldWidth(), this.controlHeight,
         Component.translatable(hintKey));
      box.setMaxLength(4096);
      box.setValue(value == null ? "" : value);
      box.setHint(Component.translatable(hintKey));
      this.addRenderableWidget(box);
      return box;
   }

   private int fieldX() { return this.compact ? this.panelX + 10 : this.panelX + 150; }
   private int fieldWidth() { return this.compact ? this.panelWidth - 20 : this.panelWidth - 170; }
   private int rowFieldY(int row, int rowH) {
      int y = this.contentTop + row * rowH;
      return y + Math.max(0, (rowH - this.controlHeight) / 2);
   }

   private void switchPage(Page next) {
      if (next == null || next == this.page) return;
      this.captureDrafts();
      this.page = next;
      this.saveError = null;
      this.init();
   }

   private void loadDrafts() {
      if (this.draftsLoaded) return;
      this.baiduEndpointDraft = ClientConfig.configuredBaiduBaikeEndpoint();
      this.wikimediaDraft = ClientConfig.configuredWikimediaApiBase();
      this.atlasRegionalDraft = ClientConfig.configuredAtlasRegionalEndpoint();
      this.atlasGlobalDraft = ClientConfig.configuredAtlasGlobalEndpoint();
      this.draftsLoaded = true;
   }

   private void captureDrafts() {
      if (!this.draftsLoaded || this.firstField == null || this.fieldPage == null) return;
      if (this.fieldPage == Page.PROVIDERS) {
         this.baiduEndpointDraft = value(this.firstField);
         if (this.secondField != null) this.wikimediaDraft = value(this.secondField);
      } else {
         this.atlasTokenDraft = value(this.firstField);
         if (this.secondField != null) this.atlasRegionalDraft = value(this.secondField);
         if (this.thirdField != null) this.atlasGlobalDraft = value(this.thirdField);
      }
   }

   private void save() {
      this.captureDrafts();
      this.saveError = null;
      if (!validHttpsEndpoint(this.baiduEndpointDraft, false)
         || !validHttpsEndpoint(this.atlasRegionalDraft, true)
         || !validHttpsEndpoint(this.atlasGlobalDraft, true)
         || !validWikimediaEndpoint(this.wikimediaDraft)) {
         this.saveError = Component.translatable("gui.tellus_minimap.knowledge_sources.invalid_endpoint");
         return;
      }

      String oldBaidu = ClientConfig.configuredBaiduBaikeEndpoint();
      String oldRegional = ClientConfig.configuredAtlasRegionalEndpoint();
      String oldGlobal = ClientConfig.configuredAtlasGlobalEndpoint();
      String oldWiki = ClientConfig.configuredWikimediaApiBase();
      try {
         ClientConfig.saveKnowledgeEndpoints(this.baiduEndpointDraft, this.atlasRegionalDraft, this.atlasGlobalDraft, this.wikimediaDraft);
         if (!CredentialStore.systemOverride(ATLAS_TOKEN) && !this.atlasTokenDraft.isBlank()) {
            try {
               CredentialStore.setLocal(ATLAS_TOKEN, this.atlasTokenDraft);
            } catch (RuntimeException credentialFailure) {
               ClientConfig.saveKnowledgeEndpoints(oldBaidu, oldRegional, oldGlobal, oldWiki);
               throw credentialFailure;
            }
         }
         this.atlasTokenDraft = "";
         AtlasSession.get().clearSession();
         this.onClose();
      } catch (RuntimeException failure) {
         this.saveError = Component.translatable("gui.tellus_minimap.knowledge_sources.save_failed");
      }
   }

   private static boolean validHttpsEndpoint(String value, boolean allowBlank) {
      if (value == null || value.isBlank()) return allowBlank;
      try {
         URI uri = URI.create(value.trim());
         return "https".equalsIgnoreCase(uri.getScheme())
            && uri.getHost() != null && !uri.getHost().isBlank()
            && uri.getUserInfo() == null
            && (uri.getRawQuery() == null || uri.getRawQuery().isBlank())
            && uri.getRawFragment() == null;
      } catch (RuntimeException invalid) {
         return false;
      }
   }

   private static boolean validWikimediaEndpoint(String value) {
      if (value == null || value.isBlank()) return true;
      return validHttpsEndpoint(value.replace("{lang}", "en"), false);
   }

   private void defaults() {
      this.captureDrafts();
      if (this.page == Page.PROVIDERS) {
         this.baiduEndpointDraft = "https://appbuilder.baidu.com/v2/baike/lemma/get_content";
         this.wikimediaDraft = "https://{lang}.wikipedia.org";
      } else {
         // Defaults remove custom gateways, but never silently erase a stored secret.
         this.atlasRegionalDraft = "";
         this.atlasGlobalDraft = "";
         this.atlasTokenDraft = "";
      }
      this.init();
   }

   private static String value(EditBox box) { return box == null ? "" : box.getValue().trim(); }

   @Override
   public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
      ClientScreenCompat.renderBackground(this, graphics, mouseX, mouseY, delta);
      TellusUi.elevatedCard(graphics, this.panelX, this.panelY, this.panelWidth, this.panelHeight, TellusUi.PANEL_GLASS, 1.0F);
      int x = this.panelX + 10;
      int w = this.panelWidth - 20;
      graphics.drawString(this.font, this.font.plainSubstrByWidth(this.title.getString(), Math.max(30, w)), x,
         this.panelY + (this.compact ? 6 : 10), TellusUi.TEXT, false);

      if (!this.compact) {
         int rows = 3;
         int tabH = 20;
         int headerY = this.panelY + 27;
         int rowH = Math.max(12, (this.footerY - 7 - (headerY + tabH + 9)) / rows);
         String[] labels = this.page == Page.PROVIDERS
            ? new String[]{"gui.tellus_minimap.knowledge_sources.baidu_endpoint", "gui.tellus_minimap.knowledge_sources.wikimedia_base", "gui.tellus_minimap.knowledge_sources.baidu_key"}
            : new String[]{"gui.tellus_minimap.knowledge_sources.atlas_token", "gui.tellus_minimap.knowledge_sources.atlas_regional", "gui.tellus_minimap.knowledge_sources.atlas_global"};
         int y = this.contentTop;
         for (String label : labels) {
            graphics.drawString(this.font, this.font.plainSubstrByWidth(Component.translatable(label).getString(), 126), this.panelX + 10, y + Math.max(5, rowH / 2 - 4), TellusUi.SECONDARY, false);
            y += rowH;
         }
      }

      if (this.page == Page.GATEWAY && CredentialStore.source(ATLAS_TOKEN) != CredentialStore.Source.NONE) {
         Component note = Component.translatable(CredentialStore.systemOverride(ATLAS_TOKEN)
            ? "gui.tellus_minimap.knowledge_sources.jvm_override" : "gui.tellus_minimap.knowledge_sources.token_saved_notice");
         int max = Math.max(30, this.panelWidth / 2 - 14);
         String text = this.font.plainSubstrByWidth(note.getString(), max);
         graphics.drawString(this.font, text, this.panelX + this.panelWidth - 10 - this.font.width(text), this.panelY + (this.compact ? 6 : 10), TellusUi.MUTED, false);
      }
      if (this.saveError != null) {
         String text = this.font.plainSubstrByWidth(this.saveError.getString(), Math.max(30, w / 2));
         graphics.drawString(this.font, text, this.panelX + this.panelWidth - 10 - this.font.width(text), this.panelY + (this.compact ? 6 : 10), TellusUi.ERROR, false);
      }
      super.render(graphics, mouseX, mouseY, delta);
   }

   @Override
   public void onClose() {
      if (this.minecraft != null) this.minecraft.setScreen(this.parent);
   }

   private enum Page { PROVIDERS, GATEWAY }
}
