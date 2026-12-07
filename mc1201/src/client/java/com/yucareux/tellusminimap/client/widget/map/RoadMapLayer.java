package com.yucareux.tellusminimap.client.widget.map;

import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import com.yucareux.tellusminimap.client.minimap.ClientRoadNavigation;
import com.yucareux.tellusminimap.common.road.ClientRoadTiles;
import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import com.yucareux.tellusminimap.common.road.RoadTile;
import com.yucareux.tellusminimap.geo.EarthProjection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Per-map cache of road polylines in the active provider's pixel coordinate system. */
public final class RoadMapLayer {
    @FunctionalInterface
    public interface Stroke {
        void draw(float x, float y, float dx, float dy, int argb, int width);
    }
    private record Pixel(int x, int y) {}
    private record Path(List<Pixel> points, int argb, int width, int minX, int maxX, int minY, int maxY) {
        boolean nearViewport(SlippyMap map, int scale) {
            double top = map.getCameraY() - scale, bottom = top + (map.getHeight() + 2.0) * scale;
            if (minY > bottom || maxY < top) return false;
            double period = Math.scalb(256.0, map.getCameraZoom());
            if (maxX - (double)minX >= period / 2) return true;
            int middle = (int)(((long)maxX + minX) / 2);
            double offset = (double)map.nearestWrappedPixelX(middle) - middle;
            double left = map.getCameraX() - scale;
            return maxX + offset >= left && minX + offset <= left + (map.getWidth() + 2.0) * scale;
        }
    }
    private static final class TilePaths {
        int nextRoad;
        final List<Path> paths = new ArrayList<>();
    }
    private final Map<RoadTile, TilePaths> projected = new IdentityHashMap<>();
    private List<RoadTile> nearby = List.of();
    private List<SlippyMapPoint> sourceRoute;
    private List<Pixel> route = List.of();
    private Object provider;
    private int zoom = -1, centerX, centerZ;
    private long revision = -1, nextRequest;

    public void draw(SlippyMap map, int guiScale, float opacity, Stroke stroke) {
        if (!ClientRoadTiles.available() || !ClientGeoState.isTellusWorld()) {
            clear();
            return;
        }
        if (provider != map.getProvider() || zoom != map.getCameraZoom()) {
            clear();
            provider = map.getProvider();
            zoom = map.getCameraZoom();
        }
        SlippyMapPoint center = map.getCenterWgs84();
        double scale = ClientGeoState.worldScale();
        int tx = RoadTile.index(EarthProjection.longitudeToBlockX(center.getLongitude(), scale, ClientGeoState.originLongitude()));
        int tz = RoadTile.index(EarthProjection.latToBlockZ(center.getLatitude(), scale, ClientGeoState.projectionMode(), ClientGeoState.originLatitude()));
        double worldPixels = Math.scalb(256.0, zoom);
        double pixelsPerTile = worldPixels * RoadTile.SIZE / (360.0 * EarthProjection.blocksPerDegree(scale) * guiScale);
        if (pixelsPerTile >= 20) {
            updateNearby(map, tx, tz, pixelsPerTile);
            int remaining = 1500;
            int projectionBudget = 2048;
            for (RoadTile tile : nearby) {
                TilePaths cache = projected.computeIfAbsent(tile, ignored -> new TilePaths());
                while (projectionBudget > 0 && cache.nextRoad < tile.roads().size()) {
                    Road road = tile.roads().get(cache.nextRoad++);
                    projectionBudget -= road.points().size();
                    Path path = projectRoad(map, road, guiScale);
                    if (path != null) cache.paths.add(path);
                }
                for (Path path : cache.paths) {
                    if (!path.nearViewport(map, guiScale)) continue;
                    remaining -= drawPath(map, path.points, guiScale, path.argb, path.width, opacity, stroke, remaining);
                    if (remaining <= 0) break;
                }
                if (remaining <= 0) break;
            }
        }
        List<SlippyMapPoint> current = ClientRoadNavigation.line();
        if (current != sourceRoute) {
            sourceRoute = current;
            route = project(map, current, Function.identity(), guiScale);
        }
        drawPath(map, route, guiScale, 0xFF42CEF5, 3, opacity, stroke, Integer.MAX_VALUE);
    }

    private void updateNearby(SlippyMap map, int tx, int tz, double pixelsPerTile) {
        long currentRevision = ClientRoadTiles.revision();
        if (currentRevision != revision || centerX != tx || centerZ != tz) {
            centerX = tx;
            centerZ = tz;
            revision = currentRevision;
            nearby = ClientRoadTiles.snapshot().stream()
                .filter(t -> Math.abs(t.tileX() - tx) <= 2 && Math.abs(t.tileZ() - tz) <= 2)
                .sorted(Comparator.comparingInt(t -> Math.abs(t.tileX() - tx) + Math.abs(t.tileZ() - tz))).toList();
            Map<RoadTile, TilePaths> retained = new IdentityHashMap<>();
            for (RoadTile tile : nearby) if (projected.containsKey(tile)) retained.put(tile, projected.get(tile));
            projected.clear();
            projected.putAll(retained);
        }
        long now = System.nanoTime();
        if (now < nextRequest) return;
        nextRequest = now + 500_000_000L;
        int radiusX = Math.min(2, (int)Math.ceil(map.getWidth() / (2 * pixelsPerTile)));
        int radiusZ = Math.min(2, (int)Math.ceil(map.getHeight() / (2 * pixelsPerTile)));
        ClientRoadTiles.requestBackground(tx, tz);
        for (int radius = 1; radius <= 2; radius++) {
            for (int dx = -radiusX; dx <= radiusX; dx++) {
                for (int dz = -radiusZ; dz <= radiusZ; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == radius) ClientRoadTiles.requestBackground(tx + dx, tz + dz);
                }
            }
        }
    }

    private static Path projectRoad(SlippyMap map, Road road, int guiScale) {
        List<Pixel> points = project(map, road.points(), RoadMapLayer::geoPoint, guiScale);
        if (points.size() < 2) return null;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (Pixel p : points) {
            minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
            minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
        }
        int color = road.bridge() ? 0xDDD8B877 : road.tunnel() ? 0xA4AD9DAF : 0xB9E2B367;
        return new Path(points, color, 1, minX, maxX, minY, maxY);
    }

    private static SlippyMapPoint geoPoint(RoadPoint point) {
        double scale = ClientGeoState.worldScale();
        return new SlippyMapPoint(
            EarthProjection.blockZToLat(point.z(), scale, ClientGeoState.projectionMode(), ClientGeoState.originLatitude()),
            EarthProjection.blockXToLongitude(point.x(), scale, ClientGeoState.originLongitude()));
    }

    private static <T> List<Pixel> project(SlippyMap map, List<T> points, Function<T, SlippyMapPoint> toGeo, int guiScale) {
        List<Pixel> result = new ArrayList<>();
        Pixel previous = null;
        for (int i = 0; i < points.size(); i++) {
            SlippyMapPoint p = map.toProviderPoint(toGeo.apply(points.get(i)));
            int x = p.getX(map.getCameraZoom()), y = p.getY(map.getCameraZoom());
            if (previous != null && Math.abs(x - previous.x) < guiScale && Math.abs(y - previous.y) < guiScale
                && i + 1 < points.size()) continue;
            previous = new Pixel(x, y);
            result.add(previous);
        }
        return result;
    }

    private static int drawPath(SlippyMap map, List<Pixel> path, int scale, int argb, int width,
                                float opacity, Stroke stroke, int budget) {
        if (path.size() < 2) return 0;
        double period = Math.scalb(256.0, map.getCameraZoom());
        int color = (argb & 0x00FFFFFF) | (Math.round((argb >>> 24) * opacity) << 24);
        int drawn = 0;
        Pixel a = path.get(0);
        for (int i = 1; i < path.size() && drawn < budget; i++) {
            Pixel b = path.get(i);
            double x = (map.nearestWrappedPixelX(a.x) - (double)map.getCameraX()) / scale;
            double y = (a.y - (double)map.getCameraY()) / scale;
            double dx = Math.IEEEremainder((double)b.x - a.x, period) / scale;
            double dy = ((double)b.y - a.y) / scale;
            a = b;
            if (dx == 0 && dy == 0) continue;
            // Clip in parameter space before the pose transform, including lines crossing the viewport.
            double enter = 0, leave = 1;
            if (dx == 0) {
                if (x < -width || x > map.getWidth() + width) continue;
            } else {
                double l = (-width - x) / dx, r = (map.getWidth() + width - x) / dx;
                enter = Math.max(enter, Math.min(l, r));
                leave = Math.min(leave, Math.max(l, r));
            }
            if (dy == 0) {
                if (y < -width || y > map.getHeight() + width) continue;
            } else {
                double t = (-width - y) / dy, btm = (map.getHeight() + width - y) / dy;
                enter = Math.max(enter, Math.min(t, btm));
                leave = Math.min(leave, Math.max(t, btm));
            }
            if (leave <= enter) continue;
            stroke.draw((float)(x + dx * enter), (float)(y + dy * enter),
                (float)(dx * (leave - enter)), (float)(dy * (leave - enter)), color, width);
            drawn++;
        }
        return drawn;
    }

    private void clear() {
        if (revision == -1 && zoom == -1) return;
        projected.clear();
        nearby = List.of();
        sourceRoute = null;
        route = List.of();
        revision = -1;
        zoom = -1;
        nextRequest = 0;
    }
}
