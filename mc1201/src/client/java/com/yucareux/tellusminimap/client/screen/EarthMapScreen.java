package com.yucareux.tellusminimap.client.screen;

import com.yucareux.tellusminimap.client.atlas.ui.GeoEncyclopediaScreen;
import com.yucareux.tellusminimap.client.atlas.ui.MapKnowledgeCard;
import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.geo.AddressLabel;
import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.geo.ClientLocationLabelManager;
import com.yucareux.tellusminimap.client.map.ClientMapAnimationState;
import com.yucareux.tellusminimap.client.map.ClientMapSourceState;
import com.yucareux.tellusminimap.client.map.ClientMapViewState;
import com.yucareux.tellusminimap.client.map.MapTileProvider;
import com.yucareux.tellusminimap.client.minimap.ClientMapNavigationState;
import com.yucareux.tellusminimap.client.minimap.ClientRoadNavigation;
import com.yucareux.tellusminimap.common.road.ClientRoadTiles;
import com.yucareux.tellusminimap.client.minimap.ClientMinimapState;
import com.yucareux.tellusminimap.client.minimap.TellusMinimapSettings;
import com.yucareux.tellusminimap.client.ui.TellusButton;
import com.yucareux.tellusminimap.client.ui.TellusIcons;
import com.yucareux.tellusminimap.client.ui.DistanceFormatter;
import com.yucareux.tellusminimap.client.ui.TellusMetrics;
import com.yucareux.tellusminimap.client.ui.TellusMotion;
import com.yucareux.tellusminimap.client.ui.TellusUi;
import com.yucareux.tellusminimap.client.widget.map.PlaceSearchService;
import com.yucareux.tellusminimap.client.widget.map.PlaceSearchWidget;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapWidget;
import com.yucareux.tellusminimap.client.widget.map.component.MarkerMapComponent;
import com.yucareux.tellusminimap.client.widget.map.component.PlayerPositionMapComponent;
import com.yucareux.tellusminimap.common.network.ClientNetworkBridge;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * Full-map spatial workspace. The map is the canvas; search, target context and actions are floating
 * tools that adapt to the available GUI width instead of reserving permanent chrome.
 */
public final class EarthMapScreen extends Screen {
   // Screen.render must not blur content already drawn by this screen.
   public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float delta) {
   }

    private static final int SEARCH_ZOOM = 12;
    private static final long ENTRANCE_NANOS = 190_000_000L;

    private final Screen parent;
    private final double initialLatitude;
    private final double initialLongitude;
    private double viewLatitude;
    private double viewLongitude;
    private final ClientLocationLabelManager locationLabelManager = new ClientLocationLabelManager();
    private final MapKnowledgeCard knowledgeCard = new MapKnowledgeCard();

    private SlippyMapWidget mapWidget;
    private MarkerMapComponent targetMarker;
    private PlayerPositionMapComponent playerMarker;
    private PlaceSearchWidget searchWidget;
    private TellusButton settingsButton;
    private TellusButton centerButton;
    private TellusButton teleportButton;
    private TellusButton detailsButton;
    private TellusButton clearTargetButton;

    private TargetLayout targetLayout = TargetLayout.FLOATING;
    private int targetPanelX;
    private int targetPanelY;
    private int targetPanelWidth;
    private int targetPanelHeight;

    private boolean preserveLocationCacheOnRemove;
    private long screenOpenedNanos;
    private long lastFrameNanos;
    private float targetPanelVisibility;
    private float mapLoadingVisibility;
    private long loadingStartedNanos;
    private long loadingVisibleSinceNanos;
    private boolean loadingWasActive;

    public EarthMapScreen(Screen parent, double latitude, double longitude) {
        super(Component.translatable("gui.tellus_minimap.map"));
        this.parent = parent;
        this.initialLatitude = latitude;
        this.initialLongitude = longitude;
        this.viewLatitude = latitude;
        this.viewLongitude = longitude;
    }

    public static void openFromPlayer(Screen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !ClientGeoState.isTellusWorld()) return;
        ClientGeoState.GeoPoint point = ClientGeoState.playerGeoPoint(minecraft.player);
        minecraft.setScreen(new EarthMapScreen(parent, point.latitude(), point.longitude()));
    }

    @Override
    protected void init() {
        if (this.mapWidget != null) this.mapWidget.close();
        if (this.searchWidget != null) this.searchWidget.close();

        this.screenOpenedNanos = System.nanoTime();
        this.lastFrameNanos = 0L;
        this.mapLoadingVisibility = 0.0F;
        this.loadingStartedNanos = 0L;
        this.loadingVisibleSinceNanos = 0L;
        this.loadingWasActive = false;

        MapTileProvider provider = ClientMapSourceState.resolve();
        // Full-canvas map. A four-pixel internal tile safety inset remains inside SlippyMapWidget.
        this.mapWidget = new SlippyMapWidget(0, 0, Math.max(1, this.width), Math.max(1, this.height), provider);
        this.mapWidget.enableRoadLayer();
        this.playerMarker = new PlayerPositionMapComponent(new SlippyMapPoint(this.initialLatitude, this.initialLongitude));
        ClientMapNavigationState.GeoMarker savedTarget = ClientMapNavigationState.navigationTarget();
        this.targetMarker = new MarkerMapComponent(savedTarget == null ? null : new SlippyMapPoint(savedTarget.latitude(), savedTarget.longitude()))
            .allowMovement()
            .onMove(point -> {
                this.locationLabelManager.clear();
                this.targetMarker.setVisible(true);
                ClientMapNavigationState.setNavigationTarget(point.getLatitude(), point.getLongitude());
            });
        this.targetMarker.setVisible(savedTarget != null);
        this.targetPanelVisibility = savedTarget == null ? 0.0F : 1.0F;
        this.mapWidget.addComponent(this.playerMarker);
        this.mapWidget.addComponent(this.targetMarker);

        this.layoutTargetPanel();
        this.mapWidget.getMap().focus(this.viewLatitude, this.viewLongitude, ClientMapViewState.zoom(), this.focusOffsetX(), this.focusOffsetY());

        int edge = TellusMetrics.MAP_EDGE;
        int gap = TellusMetrics.SPACE_2;
        int settingsSize = TellusMetrics.ICON_BUTTON_SIZE;
        int availableSearch = Math.max(96, this.width - edge * 2 - settingsSize - gap);
        int searchWidth = Mth.clamp(availableSearch, Math.min(TellusMetrics.SEARCH_MIN_WIDTH, availableSearch), TellusMetrics.SEARCH_MAX_WIDTH);
        int searchX = edge;
        int toolbarY = TellusMetrics.MAP_EDGE;
        this.searchWidget = new PlaceSearchWidget(searchX, toolbarY, searchWidth, TellusMetrics.SEARCH_HEIGHT, new PlaceSearchService(), this::handleSearch);
        this.settingsButton = TellusButton.icon(
            searchX + searchWidth + gap, toolbarY, settingsSize,
            TellusIcons.Glyph.SETTINGS,
            Component.translatable("gui.tellus_minimap.map.settings"),
            b -> this.openMapSettings()
        );

        this.addRenderableOnly(this.mapWidget);
        this.addRenderableWidget(this.searchWidget);
        this.addRenderableWidget(this.settingsButton);

        this.centerButton = this.addRenderableWidget(TellusButton.icon(
            0, 0, TellusMetrics.ICON_BUTTON_SIZE,
            TellusIcons.Glyph.LOCATION,
            Component.translatable("gui.tellus_minimap.map.center_player"),
            b -> this.centerOnPlayer()
        ));

        this.detailsButton = this.addRenderableWidget(TellusButton.ghost(
            0, 0, 82, TellusMetrics.CONTROL_HEIGHT,
            Component.translatable("gui.tellus_minimap.map.view_details"),
            b -> this.openEncyclopedia()
        ));
        this.teleportButton = this.addRenderableWidget(TellusButton.primary(
            0, 0, 82, TellusMetrics.CONTROL_HEIGHT,
            Component.translatable("gui.tellus_minimap.teleport"),
            b -> this.sendTeleport()
        ));
        this.clearTargetButton = this.addRenderableWidget(TellusButton.icon(
            0, 0, 17,
            TellusIcons.Glyph.CLOSE,
            Component.translatable("gui.tellus_minimap.map.clear_target"),
            b -> this.clearTarget()
        ));

        this.layoutContextualControls();
        // Register map input after overlay widgets so search/actions own their hit regions.
        this.addWidget(this.mapWidget);
        this.updateContextualControls();
        this.updateMapSafeAreas();
        this.setInitialFocus(this.searchWidget);
    }

    @Override
    public boolean isPauseScreen() {
        return !ClientRoadTiles.available() && super.isPauseScreen();
    }

    @Override
    public void tick() {
        super.tick();
        if (this.searchWidget != null) this.searchWidget.tick();
        this.updatePlayerMarker();
        if (this.mapWidget != null) this.captureViewCenter();
        this.updateContextualControls();
    }

    private void updateContextualControls() {
        boolean hasTarget = this.hasTarget();
        boolean controlsReady = hasTarget && (ClientMapAnimationState.reducedMotion() || this.targetPanelVisibility >= 0.42F);
        if (this.detailsButton != null) {
            this.detailsButton.visible = controlsReady && ClientMinimapState.encyclopediaEnabled();
            this.detailsButton.active = this.detailsButton.visible;
        }
        if (this.teleportButton != null) {
            this.teleportButton.visible = controlsReady && ClientGeoState.canTeleport() && ClientNetworkBridge.canTeleport();
            this.teleportButton.active = this.teleportButton.visible && this.canTeleport();
            this.teleportButton.setMessage(this.teleportLabel());
        }
        if (this.clearTargetButton != null) {
            this.clearTargetButton.visible = controlsReady;
            this.clearTargetButton.active = controlsReady;
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        this.updatePresentationMotion();
        TellusUi.fillBackground(graphics, this.width, this.height);
        super.render(graphics, mouseX, mouseY, delta);

        this.renderKnowledgeCard(graphics, mouseX, mouseY);

        if (this.targetPanelVisibility > 0.01F && this.hasTarget()) {
            PanelPosition animated = this.animatedTargetPanelPosition();
            this.positionTargetButtons(animated.x(), animated.y());
            this.renderTargetPanel(graphics, animated.x(), animated.y(), this.targetPanelVisibility);
            // Redraw contextual controls above the panel surface.
            if (this.detailsButton != null && this.detailsButton.visible) this.detailsButton.render(graphics, mouseX, mouseY, delta);
            if (this.teleportButton != null && this.teleportButton.visible) this.teleportButton.render(graphics, mouseX, mouseY, delta);
            if (this.clearTargetButton != null && this.clearTargetButton.visible) this.clearTargetButton.render(graphics, mouseX, mouseY, delta);
        }

        this.renderMapLoadingIndicator(graphics);
        this.renderControlTooltips(graphics, mouseX, mouseY);

        // Search is the topmost command surface; redraw so suggestions always win over an inspector.
        if (this.searchWidget != null) this.searchWidget.render(graphics, mouseX, mouseY, delta);
        if (this.settingsButton != null) this.settingsButton.render(graphics, mouseX, mouseY, delta);
        if (this.centerButton != null) this.centerButton.render(graphics, mouseX, mouseY, delta);
        this.renderEntranceVeil(graphics);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (this.searchWidget != null && this.searchWidget.isMouseOver(mouseX, mouseY)) {
            // EditBox focus has two owners in Screen: the child itself and Screen's focused child.
            // Keep them in sync so keyboard/IME events reach the search field after any text-area click.
            this.setFocused(this.searchWidget);
            this.searchWidget.setFocused(true);
            return this.searchWidget.mouseClicked(mouseX, mouseY, button);
        }
        if (this.searchWidget != null && this.searchWidget.isFocused()) {
            this.searchWidget.setFocused(false);
            this.setFocused(null);
        }
        if (this.knowledgeCard.mouseClicked(mouseX, mouseY, button)) {
            this.openEncyclopedia();
            return true;
        }
        if (this.targetPanelVisibility > 0.01F && this.hasTarget()) {
            PanelPosition p = this.animatedTargetPanelPosition();
            if (mouseX >= p.x() && mouseX < p.x() + this.targetPanelWidth && mouseY >= p.y() && mouseY < p.y() + this.targetPanelHeight) {
                if (this.clearTargetButton != null && this.clearTargetButton.visible && this.clearTargetButton.mouseClicked(mouseX, mouseY, button)) return true;
                if (this.detailsButton != null && this.detailsButton.visible && this.detailsButton.mouseClicked(mouseX, mouseY, button)) return true;
                if (this.teleportButton != null && this.teleportButton.visible && this.teleportButton.mouseClicked(mouseX, mouseY, button)) return true;
                // Blank panel space is not a map click/drag target.
                return button == 0;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** Minecraft 1.20.1 scroll signature. */
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        return this.handleMouseScrolled(mouseX, mouseY, amount);
    }

    /** Minecraft 1.21.1 scroll signature. Horizontal wheel input is intentionally ignored. */
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        return this.handleMouseScrolled(mouseX, mouseY, verticalAmount);
    }

    private boolean handleMouseScrolled(double mouseX, double mouseY, double verticalAmount) {
        int before = this.mapWidget == null ? -1 : this.mapWidget.getMap().getCameraZoom();
        boolean handled = false;
        if (this.searchWidget != null && this.searchWidget.isMouseOver(mouseX, mouseY)) {
            handled = this.searchWidget.handleMouseScrolled(mouseX, mouseY, verticalAmount);
        }
        if (!handled && this.mapWidget != null && this.mapWidget.isMouseOver(mouseX, mouseY)) {
            handled = this.mapWidget.handleMouseScrolled(mouseX, mouseY, verticalAmount);
        }
        if (handled && this.mapWidget != null) {
            int after = this.mapWidget.getMap().getCameraZoom();
            if (after != before) ClientMapViewState.setZoom(after);
        }
        return handled;
    }

    @Override
    public void onClose() {
        this.closeScreen();
    }

    @Override
    public void removed() {
        if (this.mapWidget != null) this.mapWidget.close();
        if (this.searchWidget != null) this.searchWidget.close();
        this.knowledgeCard.close();
        if (!this.preserveLocationCacheOnRemove) this.locationLabelManager.clear();
        this.preserveLocationCacheOnRemove = false;
        super.removed();
    }

    private void openMapSettings() {
        this.captureViewCenter();
        if (this.minecraft != null) {
            this.preserveLocationCacheOnRemove = true;
            this.minecraft.setScreen(new EarthMapSettingsScreen(this));
        }
    }

    private void captureViewCenter() {
        if (this.mapWidget == null) return;
        SlippyMapPoint center = this.mapWidget.getMap().getCenterWgs84();
        if (Double.isFinite(center.getLatitude()) && Double.isFinite(center.getLongitude())) {
            this.viewLatitude = center.getLatitude();
            this.viewLongitude = center.getLongitude();
        }
    }

    private void handleSearch(double latitude, double longitude, String preferredTitle) {
        this.locationLabelManager.clear();
        if (this.targetMarker != null) {
            this.targetMarker.moveMarker(latitude, longitude);
            this.targetMarker.setVisible(true);
        }
        ClientMapNavigationState.setNavigationTarget(latitude, longitude, preferredTitle);
        this.viewLatitude = latitude;
        this.viewLongitude = longitude;
        if (this.mapWidget != null) {
            this.mapWidget.getMap().setProvider(ClientMapSourceState.resolve());
            this.mapWidget.getMap().focus(latitude, longitude, SEARCH_ZOOM, this.focusOffsetX(), this.focusOffsetY());
            ClientMapViewState.setZoom(SEARCH_ZOOM);
        }
        this.updateContextualControls();
    }

    private void openEncyclopedia() {
        if (!ClientMinimapState.encyclopediaEnabled() || this.minecraft == null) return;
        ClientGeoState.GeoPoint point = this.targetPoint();
        ClientMapNavigationState.GeoMarker target = ClientMapNavigationState.navigationTarget();
        String preferredTitle = target == null ? "" : target.preferredTitle();
        this.locationLabelManager.shareCurrentIdentity(point, 80.0);
        this.preserveLocationCacheOnRemove = true;
        this.minecraft.setScreen(new GeoEncyclopediaScreen(
            this, point.latitude(), point.longitude(), preferredTitle, this.knowledgeCard.articleFor(target)
        ));
    }

    private void clearTarget() {
        ClientMapNavigationState.clearNavigationTarget();
        if (this.targetMarker != null) this.targetMarker.setVisible(false);
        this.locationLabelManager.clear();
        this.knowledgeCard.close();
        this.updateContextualControls();
    }

    /**
     * Reports whether a knowledge-card anchor still fits inside the usable map body. The body is
     * inset by four pixels so the card never overlaps the map frame, and a collapsed (or inverted)
     * body rejects every anchor so the caller can hide the card instead of pinning it.
     */
    static boolean knowledgeCardAnchorVisible(int x, int y, int mapLeft, int mapTop, int mapRight, int mapBottom) {
        if (mapRight <= mapLeft || mapBottom <= mapTop) return false;
        return x >= mapLeft + 4 && x <= mapRight - 4 && y >= mapTop + 4 && y <= mapBottom - 4;
    }

    private void renderKnowledgeCard(GuiGraphics graphics, int mouseX, int mouseY) {
        if (!ClientConfig.mapKnowledgeCardEnabled()) {
            this.knowledgeCard.close();
            return;
        }
        if (!ClientMinimapState.encyclopediaEnabled() || !this.hasTarget() || this.mapWidget == null) {
            this.knowledgeCard.hide();
            return;
        }
        ClientMapNavigationState.GeoMarker target = ClientMapNavigationState.navigationTarget();
        SlippyMapPoint marker = this.targetMarker.getMarker();
        if (target == null || marker == null) {
            this.knowledgeCard.hide();
            return;
        }
        SlippyMapWidget.MapScreenPosition position = this.mapWidget.screenPosition(marker);
        int mapLeft = this.mapWidget.mapLeft();
        int mapTop = this.mapWidget.mapTop();
        int mapRight = this.mapWidget.mapRight();
        int mapBottom = this.mapWidget.mapBottom();
        if (this.targetPanelVisibility > 0.01F) {
            if (this.targetLayout == TargetLayout.BOTTOM_SHEET) mapBottom = Math.min(mapBottom, this.targetPanelY - 4);
            else mapRight = Math.min(mapRight, this.targetPanelX - 4);
        }
        if (mapRight <= mapLeft || mapBottom <= mapTop) {
            this.knowledgeCard.hide();
            return;
        }
        // Keep the selected place's card visible while panning or zooming. When its marker leaves
        // the viewport, pin the card to the nearest usable map edge without resetting its requests.
        int anchorX = Mth.clamp(position.x(), mapLeft + 4, Math.max(mapLeft + 4, mapRight - 4));
        int anchorY = Mth.clamp(position.y(), mapTop + 4, Math.max(mapTop + 4, mapBottom - 4));
        if (!knowledgeCardAnchorVisible(anchorX, anchorY, mapLeft, mapTop, mapRight, mapBottom)) {
            this.knowledgeCard.hide();
            return;
        }
        this.knowledgeCard.render(
            graphics, target, anchorX, anchorY, mapLeft, mapTop,
            mapRight, mapBottom, mouseX, mouseY
        );
    }

    private void centerOnPlayer() {
        if (this.minecraft == null || this.minecraft.player == null || this.mapWidget == null) return;
        ClientGeoState.GeoPoint point = ClientGeoState.playerGeoPoint(this.minecraft.player);
        this.viewLatitude = point.latitude();
        this.viewLongitude = point.longitude();
        int zoom = this.mapWidget.getMap().getCameraZoom();
        this.mapWidget.getMap().setProvider(ClientMapSourceState.resolve());
        // Explicit "center on player" always means the visual center of the map.  The target
        // inspector safe-area offset is useful when focusing a selected destination, but applying it
        // here made the player appear visibly off-centre whenever a navigation target existed.
        this.mapWidget.getMap().focus(point.latitude(), point.longitude(), zoom, 0, 0);
        if (this.playerMarker != null) this.playerMarker.move(point.latitude(), point.longitude());
    }

    private boolean canTeleport() {
        return ClientGeoState.canTeleport()
            && this.targetMarker != null
            && this.targetMarker.isVisible()
            && this.targetMarker.getMarker() != null
            && ClientNetworkBridge.canTeleport();
    }

    private void sendTeleport() {
        if (!this.canTeleport()) return;
        SlippyMapPoint marker = this.targetMarker.getMarker();
        ClientNetworkBridge.sendTeleport(marker.getLatitude(), marker.getLongitude());
        this.closeScreen();
    }

    private void updatePlayerMarker() {
        if (this.minecraft == null || this.minecraft.player == null || this.playerMarker == null || !ClientGeoState.isTellusWorld()) return;
        ClientGeoState.GeoPoint point = ClientGeoState.playerGeoPoint(this.minecraft.player);
        this.playerMarker.move(point.latitude(), point.longitude());
    }

    private boolean hasTarget() {
        return this.targetMarker != null && this.targetMarker.isVisible() && this.targetMarker.getMarker() != null;
    }

    private ClientGeoState.GeoPoint targetPoint() {
        if (this.hasTarget()) {
            SlippyMapPoint marker = this.targetMarker.getMarker();
            return new ClientGeoState.GeoPoint(marker.getLatitude(), marker.getLongitude());
        }
        if (this.mapWidget != null) {
            SlippyMapPoint center = this.mapWidget.getMap().getCenterWgs84();
            return new ClientGeoState.GeoPoint(center.getLatitude(), center.getLongitude());
        }
        return this.currentPlayerPoint();
    }

    private ClientGeoState.GeoPoint viewCenterPoint() {
        if (this.mapWidget == null) return this.currentPlayerPoint();
        SlippyMapPoint center = this.mapWidget.getMap().getCenterWgs84();
        return new ClientGeoState.GeoPoint(center.getLatitude(), center.getLongitude());
    }

    /** Contextual target surface: bottom sheet, floating card, or right inspector depending on width. */
    private void renderTargetPanel(GuiGraphics graphics, int panelX, int panelY, float visibility) {
        ClientGeoState.GeoPoint point = this.targetPoint();
        boolean draft = this.targetMarker != null && this.targetMarker.isDragging();
        if (!draft) this.locationLabelManager.updateAndGet(point, TellusMinimapSettings.get());
        AddressLabel label = draft ? AddressLabel.empty() : this.locationLabelManager.currentIfNear(point, 80.0);
        ClientMapNavigationState.GeoMarker target = ClientMapNavigationState.navigationTarget();
        String preferred = target == null || target.preferredTitle() == null ? "" : target.preferredTitle().trim();
        String place = label != null && label.hasAddress() ? label.breadcrumb() : "";
        String compactPlace = label != null && label.hasAddress() ? label.minimapText() : "";
        String coordinates = this.formatCoordinates(point.latitude(), point.longitude());
        String titleText = !preferred.isBlank() ? preferred : (!compactPlace.isBlank() ? compactPlace : Component.translatable("gui.tellus_minimap.map.selected_location").getString());
        String secondary = !place.isBlank() && !place.equalsIgnoreCase(titleText) ? place : coordinates;

        TellusUi.elevatedCard(graphics, panelX, panelY, this.targetPanelWidth, this.targetPanelHeight, TellusUi.PANEL_GLASS, visibility);
        int left = panelX + 9;
        int closeReserve = 28;
        graphics.drawString(this.font, this.fitText(titleText, this.targetPanelWidth - 18 - closeReserve), left, panelY + 7, TellusUi.alpha(TellusUi.TEXT, visibility), false);
        graphics.drawString(this.font, this.fitText(secondary, this.targetPanelWidth - 18 - closeReserve), left, panelY + 19, TellusUi.alpha(TellusUi.SECONDARY, visibility), false);

        Component route = ClientRoadNavigation.description();
        if (route != null) {
            graphics.drawString(this.font, this.fitText(route.getString(), this.targetPanelWidth - 18),
                left, panelY + 42, TellusUi.alpha(TellusUi.TEXT, visibility), false);
        }
        int infoY = panelY + 31;
        if (place.isBlank()) {
            TellusUi.spinner(graphics, left + 3, infoY + 4, 3, TellusUi.SECONDARY, visibility);
            String resolving = Component.translatable("gui.tellus_minimap.map.resolving_place").getString();
            graphics.drawString(this.font, this.fitText(resolving, this.targetPanelWidth - 36), left + 11, infoY, TellusUi.alpha(TellusUi.MUTED, visibility), false);
        } else if (!secondary.equals(coordinates)) {
            graphics.drawString(this.font, coordinates, left, infoY, TellusUi.alpha(TellusUi.MUTED, visibility), false);
        }
    }

    private void renderMapLoadingIndicator(GuiGraphics graphics) {
        if (this.mapWidget == null || this.mapLoadingVisibility <= 0.01F) return;
        String text = Component.translatable("gui.tellus_minimap.map.loading_tiles").getString();
        int textWidth = this.font.width(text);
        int width = textWidth + 28;
        int bottomReserve = this.hasTarget() && this.targetLayout == TargetLayout.BOTTOM_SHEET ? this.targetPanelHeight + 10 : 0;
        int x = Math.max(8, (this.width - width) / 2);
        int y = Math.max(42, this.height - bottomReserve - 34);
        float alpha = this.mapLoadingVisibility;
        TellusUi.elevatedCard(graphics, x, y, width, 19, TellusUi.PANEL_GLASS, alpha);
        TellusUi.spinner(graphics, x + 10, y + 9, 3, TellusUi.SECONDARY, alpha);
        graphics.drawString(this.font, text, x + 20, y + 6, TellusUi.alpha(TellusUi.SECONDARY, alpha), false);
    }

    private void renderControlTooltips(GuiGraphics graphics, int mouseX, int mouseY) {
        if (this.centerButton != null && this.centerButton.visible && this.centerButton.isMouseOver(mouseX, mouseY)) {
            graphics.renderTooltip(this.font, Component.translatable("gui.tellus_minimap.map.center_player"), mouseX, mouseY);
            return;
        }
        if (this.clearTargetButton != null && this.clearTargetButton.visible && this.clearTargetButton.isMouseOver(mouseX, mouseY)) {
            graphics.renderTooltip(this.font, Component.translatable("gui.tellus_minimap.map.clear_target"), mouseX, mouseY);
        }
    }

    private void renderEntranceVeil(GuiGraphics graphics) {
        if (ClientMapAnimationState.reducedMotion() || this.screenOpenedNanos <= 0L) return;
        long elapsed = Math.max(0L, System.nanoTime() - this.screenOpenedNanos);
        float t = Mth.clamp((float)(elapsed / (double)ENTRANCE_NANOS), 0.0F, 1.0F);
        if (t >= 1.0F) return;
        float opacity = 1.0F - TellusUi.easeOutCubic(t);
        graphics.fill(0, 0, this.width, this.height, TellusUi.alpha(TellusUi.BACKGROUND, opacity));
    }

    private void updatePresentationMotion() {
        float dt = this.frameSeconds();
        boolean hasTarget = this.hasTarget();
        if (ClientMapAnimationState.reducedMotion()) {
            this.targetPanelVisibility = hasTarget ? 1.0F : 0.0F;
        } else {
            this.targetPanelVisibility = TellusMotion.chase(this.targetPanelVisibility, hasTarget ? 1.0F : 0.0F, TellusMotion.PANEL_SPEED, dt);
        }

        float loadingTarget = this.loadingPresentationTarget();
        if (ClientMapAnimationState.reducedMotion()) this.mapLoadingVisibility = loadingTarget;
        else this.mapLoadingVisibility = TellusMotion.chase(this.mapLoadingVisibility, loadingTarget, TellusMotion.LOADING_SPEED, dt);

        this.updateMapSafeAreas();
        this.layoutContextualControls();
        this.updateContextualControls();
    }

    /** Delayed reveal + minimum visible time suppresses sub-120ms loading flicker. */
    private float loadingPresentationTarget() {
        boolean loading = this.mapWidget != null && this.mapWidget.loadingTileCount() > 0;
        long now = System.nanoTime();
        if (loading) {
            if (!this.loadingWasActive) {
                this.loadingStartedNanos = now;
                this.loadingWasActive = true;
            }
            if (now - this.loadingStartedNanos >= TellusMotion.LOADING_REVEAL_DELAY_NANOS) {
                if (this.loadingVisibleSinceNanos == 0L) this.loadingVisibleSinceNanos = now;
                return 1.0F;
            }
            return 0.0F;
        }
        this.loadingWasActive = false;
        this.loadingStartedNanos = 0L;
        if (this.loadingVisibleSinceNanos != 0L && now - this.loadingVisibleSinceNanos < TellusMotion.LOADING_MIN_VISIBLE_NANOS) return 1.0F;
        this.loadingVisibleSinceNanos = 0L;
        return 0.0F;
    }

    private void layoutTargetPanel() {
        int edge = TellusMetrics.MAP_EDGE;
        int routeHeight = ClientRoadTiles.available() ? 12 : 0;
        if (this.width < TellusMetrics.BREAKPOINT_FLOATING) {
            this.targetLayout = TargetLayout.BOTTOM_SHEET;
            this.targetPanelWidth = Math.max(180, this.width - edge * 2);
            this.targetPanelHeight = TellusMetrics.TARGET_SHEET_HEIGHT + routeHeight;
            this.targetPanelX = edge;
            this.targetPanelY = this.height - this.targetPanelHeight - edge;
        } else {
            // Keep the selected-place surface deliberately compact even on wide screens. The map
            // remains the primary visual surface; details belong in the encyclopedia screen.
            this.targetLayout = TargetLayout.FLOATING;
            this.targetPanelWidth = Math.min(TellusMetrics.TARGET_FLOATING_WIDTH, this.width - edge * 2);
            this.targetPanelHeight = TellusMetrics.TARGET_FLOATING_HEIGHT + routeHeight;
            this.targetPanelX = this.width - this.targetPanelWidth - edge;
            this.targetPanelY = this.height - this.targetPanelHeight - edge;
        }
    }

    private void layoutContextualControls() {
        if (this.detailsButton == null || this.teleportButton == null || this.clearTargetButton == null) return;
        PanelPosition p = this.animatedTargetPanelPosition();
        this.positionTargetButtons(p.x(), p.y());

        int centerSize = TellusMetrics.ICON_BUTTON_SIZE;
        int centerX = this.width - centerSize - TellusMetrics.MAP_EDGE;
        int centerY = this.height - centerSize - TellusMetrics.MAP_EDGE;
        if (this.hasTarget() && this.targetLayout == TargetLayout.FLOATING) centerY = Math.max(46, this.targetPanelY - centerSize - TellusMetrics.SPACE_3);
        if (this.hasTarget() && this.targetLayout == TargetLayout.BOTTOM_SHEET) centerY = Math.max(46, this.targetPanelY - centerSize - TellusMetrics.SPACE_3);
        if (this.centerButton != null) {
            this.centerButton.setX(centerX);
            this.centerButton.setY(centerY);
        }
    }

    private PanelPosition animatedTargetPanelPosition() {
        float eased = TellusUi.easeOutCubic(this.targetPanelVisibility);
        int x = this.targetPanelX;
        int y = this.targetPanelY;
        if (this.targetLayout == TargetLayout.INSPECTOR) x += Math.round((1.0F - eased) * 12.0F);
        else y += Math.round((1.0F - eased) * 10.0F);
        return new PanelPosition(x, y);
    }

    private void positionTargetButtons(int panelX, int panelY) {
        int pad = 7;
        int actionY = panelY + this.targetPanelHeight - TellusMetrics.CONTROL_HEIGHT - 5;
        int closeSize = 17;
        if (this.clearTargetButton != null) {
            this.clearTargetButton.setX(panelX + this.targetPanelWidth - closeSize - 4);
            this.clearTargetButton.setY(panelY + 4);
        }
        int available = this.targetPanelWidth - pad * 2;
        int gap = 4;
        boolean detailsVisible = ClientMinimapState.encyclopediaEnabled();
        boolean teleportPossible = ClientGeoState.canTeleport() && ClientNetworkBridge.canTeleport();
        if (detailsVisible && teleportPossible) {
            int width = (available - gap) / 2;
            this.detailsButton.setX(panelX + pad);
            this.detailsButton.setY(actionY);
            this.detailsButton.setWidth(width);
            this.teleportButton.setX(panelX + pad + width + gap);
            this.teleportButton.setY(actionY);
            this.teleportButton.setWidth(available - width - gap);
        } else {
            this.detailsButton.setX(panelX + pad);
            this.detailsButton.setY(actionY);
            this.detailsButton.setWidth(available);
            this.teleportButton.setX(panelX + pad);
            this.teleportButton.setY(actionY);
            this.teleportButton.setWidth(available);
        }
    }

    private void updateMapSafeAreas() {
        if (this.mapWidget == null) return;
        int reserved = 22;
        int attributionBottom = 22;
        int attributionRight = 0;
        if (this.targetPanelVisibility > 0.01F && this.hasTarget()) {
            if (this.targetLayout == TargetLayout.BOTTOM_SHEET) {
                reserved = this.targetPanelHeight + 10;
                attributionBottom = reserved;
            } else {
                attributionRight = this.targetPanelWidth + 10;
            }
        }
        this.mapWidget.setScaleBarBottomPadding(reserved);
        this.mapWidget.setAttributionBottomPadding(attributionBottom);
        this.mapWidget.setAttributionRightPadding(attributionRight);
    }

    private int focusOffsetX() {
        if (!this.hasTarget()) return 0;
        if (this.targetLayout == TargetLayout.FLOATING || this.targetLayout == TargetLayout.INSPECTOR) return -(this.targetPanelWidth + 10) / 2;
        return 0;
    }

    private int focusOffsetY() {
        if (!this.hasTarget()) return 0;
        if (this.targetLayout == TargetLayout.BOTTOM_SHEET) return -(this.targetPanelHeight + 10) / 2;
        return 0;
    }

    private float frameSeconds() {
        long now = System.nanoTime();
        float seconds = this.lastFrameNanos == 0L ? 1.0F / 60.0F : (float)((now - this.lastFrameNanos) / 1_000_000_000.0);
        this.lastFrameNanos = now;
        return Mth.clamp(seconds, 1.0F / 240.0F, 0.10F);
    }

    private String fitText(String value, int maxWidth) {
        if (value == null || value.isBlank() || this.font.width(value) <= maxWidth) return value == null ? "" : value;
        String ellipsis = "…";
        int bodyWidth = Math.max(1, maxWidth - this.font.width(ellipsis));
        return this.font.plainSubstrByWidth(value, bodyWidth) + ellipsis;
    }


    /** A distance-aware action label gives the player consequence information before teleporting. */
    private Component teleportLabel() {
        if (!this.hasTarget() || this.minecraft == null || this.minecraft.player == null || !ClientGeoState.isTellusWorld()) {
            return Component.translatable("gui.tellus_minimap.teleport");
        }
        ClientGeoState.GeoPoint from = ClientGeoState.playerGeoPoint(this.minecraft.player);
        ClientGeoState.GeoPoint to = this.targetPoint();
        double meters = haversineMeters(from.latitude(), from.longitude(), to.latitude(), to.longitude());
        return Component.translatable("gui.tellus_minimap.teleport.distance", DistanceFormatter.format(meters));
    }

    private static double haversineMeters(double latA, double lonA, double latB, double lonB) {
        double lat1 = Math.toRadians(latA);
        double lat2 = Math.toRadians(latB);
        double dLat = lat2 - lat1;
        double dLon = Math.toRadians(lonB - lonA);
        double sinLat = Math.sin(dLat * 0.5);
        double sinLon = Math.sin(dLon * 0.5);
        double h = sinLat * sinLat + Math.cos(lat1) * Math.cos(lat2) * sinLon * sinLon;
        return 6371008.8 * 2.0 * Math.atan2(Math.sqrt(h), Math.sqrt(Math.max(0.0, 1.0 - h)));
    }

    private String formatCoordinates(double latitude, double longitude) {
        String ns = latitude >= 0.0 ? "N" : "S";
        String ew = longitude >= 0.0 ? "E" : "W";
        return String.format(Locale.ROOT, "%.4f° %s · %.4f° %s", Math.abs(latitude), ns, Math.abs(longitude), ew);
    }

    private ClientGeoState.GeoPoint currentPlayerPoint() {
        if (this.minecraft != null && this.minecraft.player != null && ClientGeoState.isTellusWorld()) {
            return ClientGeoState.playerGeoPoint(this.minecraft.player);
        }
        return new ClientGeoState.GeoPoint(this.initialLatitude, this.initialLongitude);
    }

    private void closeScreen() {
        if (this.minecraft != null) this.minecraft.setScreen(this.parent);
    }

    private enum TargetLayout { BOTTOM_SHEET, FLOATING, INSPECTOR }
    private record PanelPosition(int x, int y) {}
}
