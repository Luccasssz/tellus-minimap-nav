package com.yucareux.tellusminimap.client.widget.map.component;

import com.yucareux.tellusminimap.client.compat.ModernDraw;

import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.compat.ClientSkinCompat;
import com.yucareux.tellusminimap.client.player.ClientPlayerPositionState;
import com.yucareux.tellusminimap.client.minimap.ClientMinimapState;
import com.yucareux.tellusminimap.client.widget.map.SlippyMap;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import com.yucareux.tellusminimap.client.player.PlayerMarkerProvider;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;

/**
 * Full-map player layer backed by the same server-authoritative snapshots as the HUD minimap.
 * Remote markers therefore survive client entity unload and normal Minecraft view-distance limits.
 */
public final class PlayerPositionMapComponent implements MapComponent {
    private static final int OUTLINE_COLOR = 0xFF000000;
    private static final int SELF_OUTLINE_COLOR = 0xFFFFFFFF;
    private static final int NAME_BACKGROUND = 0xAA000000;
    private static final int NAME_TEXT = 0xFFFFFFFF;
    private SlippyMapPoint fallbackPosition;
    private boolean visible = true;

    public PlayerPositionMapComponent(SlippyMapPoint position) { this.fallbackPosition = position; }

    @Override
    public void onDrawMap(SlippyMap map, GuiGraphicsExtractor graphics, int mouseX, int mouseY, SlippyMapPoint mouse) {
        if (!visible) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !ClientGeoState.isTellusWorld()) {
            if (fallbackPosition != null) drawFallbackPosition(map, graphics);
            return;
        }

        ClientGeoState.GeoPoint self = ClientGeoState.playerGeoPoint(minecraft.player);
        drawPlayer(map, graphics, minecraft.player.getUUID(), ClientSkinCompat.forPlayer(minecraft.player, minecraft.player.getUUID()),
            minecraft.player.getYRot(), self.latitude(), self.longitude(), "", true);

        if (ClientMinimapState.showOtherPlayers()) {
            if (map.getCameraZoom() <= 6) drawRemoteClusters(map, graphics);
            else {
                for (PlayerMarkerProvider.PlayerMarker member : ClientPlayerPositionState.markers()) {
                    drawPlayer(map, graphics, member.uuid(), resolveSkin(member.uuid(), member.name()), member.yaw(),
                        member.latitude(), member.longitude(), member.name(), false);
                }
            }
        }
    }

    private void drawRemoteClusters(SlippyMap map, GuiGraphicsExtractor graphics) {
        Map<Long, Cluster> clusters = new LinkedHashMap<>();
        final int cell = 34;
        for (PlayerMarkerProvider.PlayerMarker member : ClientPlayerPositionState.markers()) {
            int[] xy = screenPoint(map, new SlippyMapPoint(member.latitude(), member.longitude()));
            int cx = Math.floorDiv(xy[0], cell);
            int cy = Math.floorDiv(xy[1], cell);
            long key = ((long)cx << 32) ^ (cy & 0xffffffffL);
            Cluster previous = clusters.get(key);
            if (previous == null) clusters.put(key, new Cluster(1, xy[0], xy[1]));
            else clusters.put(key, new Cluster(previous.count + 1, previous.x, previous.y));
        }
        for (Cluster cluster : clusters.values()) {
            if (cluster.count == 1) {
                graphics.fill(cluster.x - 3, cluster.y - 3, cluster.x + 4, cluster.y + 4, OUTLINE_COLOR);
                graphics.fill(cluster.x - 2, cluster.y - 2, cluster.x + 3, cluster.y + 3, 0xFF42D8F5);
                continue;
            }
            String text = Integer.toString(cluster.count);
            int textWidth = Minecraft.getInstance().font.width(text);
            int radius = Math.max(7, textWidth / 2 + 4);
            graphics.fill(cluster.x - radius - 1, cluster.y - 7, cluster.x + radius + 2, cluster.y + 8, OUTLINE_COLOR);
            graphics.fill(cluster.x - radius, cluster.y - 6, cluster.x + radius + 1, cluster.y + 7, 0xCC263A48);
            graphics.text(Minecraft.getInstance().font, text, cluster.x - textWidth / 2, cluster.y - 4, NAME_TEXT, false);
        }
    }

    private record Cluster(int count, int x, int y) {}

    private void drawFallbackPosition(SlippyMap map, GuiGraphicsExtractor graphics) {
        int[] xy = screenPoint(map, fallbackPosition);
        int x = xy[0], y = xy[1];
        graphics.fill(x - 4, y - 4, x + 5, y + 5, OUTLINE_COLOR);
        graphics.fill(x - 3, y - 3, x + 4, y + 4, 0xFF00FFFF);
    }

    private void drawPlayer(
        SlippyMap map, GuiGraphicsExtractor graphics, UUID uuid, Identifier skin, float yaw,
        double latitude, double longitude, String name, boolean self
    ) {
        int[] xy = screenPoint(map, new SlippyMapPoint(latitude, longitude));
        int x = xy[0], y = xy[1];
        int size = self ? 14 : 11;
        int half = size / 2;
        graphics.fill(x - half - 1, y - half - 1, x + half + 1, y + half + 1, OUTLINE_COLOR);
        if (self) graphics.outline(x - half - 2, y - half - 2, size + 4, size + 4, SELF_OUTLINE_COLOR);
        ModernDraw.blit(graphics, skin, x - half, y - half, size, size, 8.0F, 8.0F, 8, 8, 64, 64, 0xFFFFFFFF);
        ModernDraw.blit(graphics, skin, x - half, y - half, size, size, 40.0F, 8.0F, 8, 8, 64, 64, 0xFFFFFFFF);
        drawArrow(graphics, x, y, yaw, self ? 0xFFFFFF00 : 0xFF00FFFF);
        if (!self) drawName(graphics, x, y + half + 5, name);
    }

    private int[] screenPoint(SlippyMap map, SlippyMapPoint point) {
        SlippyMapPoint renderPosition = map.toProviderPoint(point);
        int scale = Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale()));
        int markerX = map.nearestWrappedPixelX(renderPosition.getX(map.getCameraZoom())) - map.getCameraX();
        int markerY = renderPosition.getY(map.getCameraZoom()) - map.getCameraY();
        return new int[]{markerX / scale, markerY / scale};
    }

    private Identifier resolveSkin(UUID uuid, String name) {
        return ClientSkinCompat.forUuid(uuid, name);
    }

    private void drawName(GuiGraphicsExtractor graphics, int x, int y, String name) {
        if (name == null || name.isBlank() || Minecraft.getInstance().font == null) return;
        String trimmed = name.length() > 12 ? name.substring(0, 12) : name;
        int width = Minecraft.getInstance().font.width(trimmed);
        graphics.fill(x - width / 2 - 2, y - 1, x + width / 2 + 3, y + 9, NAME_BACKGROUND);
        graphics.text(Minecraft.getInstance().font, trimmed, x - width / 2, y, NAME_TEXT, false);
    }

    private void drawArrow(GuiGraphicsExtractor graphics, int centerX, int centerY, float yawDegrees, int color) {
        double yaw = Math.toRadians(yawDegrees);
        double dx = -Math.sin(yaw);
        double dy = Math.cos(yaw);
        int tipX = centerX + Mth.floor(dx * 15.0);
        int tipY = centerY + Mth.floor(dy * 15.0);
        int baseX = centerX + Mth.floor(dx * 8.0);
        int baseY = centerY + Mth.floor(dy * 8.0);
        drawLineDots(graphics, baseX, baseY, tipX, tipY, OUTLINE_COLOR, 1);
        drawLineDots(graphics, baseX, baseY, tipX, tipY, color, 0);
        graphics.fill(tipX - 1, tipY - 1, tipX + 2, tipY + 2, OUTLINE_COLOR);
        graphics.fill(tipX, tipY, tipX + 1, tipY + 1, color);
    }

    private void drawLineDots(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int color, int radius) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy, x = x0, y = y0;
        while (true) {
            graphics.fill(x - radius, y - radius, x + radius + 1, y + radius + 1, color);
            if (x == x1 && y == y1) break;
            int e2 = err * 2;
            if (e2 > -dy) { err -= dy; x += sx; }
            if (e2 < dx) { err += dx; y += sy; }
        }
    }

    public void move(double latitude, double longitude) { this.fallbackPosition = new SlippyMapPoint(latitude, longitude); }
    public SlippyMapPoint getPosition() { return fallbackPosition; }
    public void setVisible(boolean visible) { this.visible = visible; }
}
