package com.yucareux.tellusminimap.common.road;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Local driving directions on the undirected road centerlines supplied by Tellus. */
public final class RoadRouter {
    public record Route(List<RoadPoint> points, double blocks) {
        public Route { points = List.copyOf(points); }
    }

    private record NodeKey(long x, long y, long z, int layer) {
        static NodeKey of(RoadPoint p, int layer) {
            // Adjacent tiles independently interpolate vertices on their shared border.
            return new NodeKey(Math.round(p.x() * 64), Math.round(p.y() * 8), Math.round(p.z() * 64), layer);
        }
    }
    private static final class Node {
        final RoadPoint point;
        final List<Node> neighbors = new ArrayList<>(3);
        Node previous;
        double cost = Double.POSITIVE_INFINITY;
        Node(RoadPoint point) { this.point = point; }
        void connect(Node other) {
            if (other == this || neighbors.contains(other)) return;
            neighbors.add(other);
            other.neighbors.add(this);
        }
    }
    private record Step(Node node, double cost, double priority) {}
    private record Endpoint(Node node, int layer) {}
    private record Split(double fraction, Node node) {}
    private record Snap(Road road, int endIndex, RoadPoint point, double fraction, double score) {
        boolean matches(Road other, int index) { return road == other && endIndex == index; }
    }

    private RoadRouter() {}

    /** Goal elevation is unknown on a 2D map. At the player's end the road deck height breaks ties. */
    public static Route find(List<RoadTile> tiles, RoadPoint player, double targetX, double targetZ, double maxSnap) {
        Snap start = null;
        Snap goal = null;
        for (RoadTile tile : tiles) {
            for (Road road : tile.roads()) {
                for (int i = 1; i < road.points().size(); i++) {
                    start = nearest(start, road, i, player.x(), player.y(), player.z(), maxSnap);
                    goal = nearest(goal, road, i, targetX, Double.NaN, targetZ, maxSnap);
                }
            }
        }
        if (start == null || goal == null) return null;

        Map<NodeKey, Node> nodes = new HashMap<>();
        Map<Long, List<Endpoint>> ends = new HashMap<>();
        for (RoadTile tile : tiles) {
            for (Road road : tile.roads()) {
                List<RoadPoint> points = road.points();
                addEndpoint(ends, nodes, points.get(0), points.get(1), tile, layer(road));
                addEndpoint(ends, nodes, points.get(points.size() - 1), points.get(points.size() - 2), tile, layer(road));
            }
        }
        Node source = new Node(start.point());
        Node destination = new Node(goal.point());
        List<Split> splits = new ArrayList<>();
        for (RoadTile tile : tiles) {
            for (Road road : tile.roads()) {
                List<RoadPoint> points = road.points();
                int layer = layer(road);
                Node previous = vertex(nodes, points.get(0), layer);
                for (int i = 1; i < points.size(); i++) {
                    Node next = vertex(nodes, points.get(i), layer);
                    splits.clear();
                    findJunctions(ends, previous, next, layer, splits);
                    if (start.matches(road, i)) splits.add(new Split(start.fraction(), source));
                    if (goal.matches(road, i)) splits.add(new Split(goal.fraction(), destination));
                    if (splits.size() > 1) splits.sort(Comparator.comparingDouble(Split::fraction));
                    for (Split split : splits) {
                        previous.connect(split.node);
                        previous = split.node;
                    }
                    previous.connect(next);
                    previous = next;
                }
            }
        }
        return search(source, destination);
    }

    private static int layer(Road road) {
        return road.bridge() ? 1 : road.tunnel() ? -1 : 0;
    }

    private static Node vertex(Map<NodeKey, Node> nodes, RoadPoint p, int layer) {
        return nodes.computeIfAbsent(NodeKey.of(p, layer), ignored -> new Node(p));
    }

    private static long cell(int x, int z) {
        return ((long)x << 32) | (z & 0xFFFFFFFFL);
    }

    private static int cellIndex(double v) { return (int)Math.floor(v / 16); }

    private static void addEndpoint(Map<Long, List<Endpoint>> ends, Map<NodeKey, Node> nodes,
                                    RoadPoint p, RoadPoint neighbor, RoadTile tile, int layer) {
        // A clipped bridge or tunnel is still on its own deck at the tile seam.
        double x = p.x() - (double)tile.tileX() * RoadTile.SIZE;
        double z = p.z() - (double)tile.tileZ() * RoadTile.SIZE;
        if ((Math.abs(x) < 1e-6 || Math.abs(x - RoadTile.SIZE) < 1e-6) && Math.abs(p.x() - neighbor.x()) > 1e-6) return;
        if ((Math.abs(z) < 1e-6 || Math.abs(z - RoadTile.SIZE) < 1e-6) && Math.abs(p.z() - neighbor.z()) > 1e-6) return;
        Endpoint end = new Endpoint(vertex(nodes, p, layer), layer);
        List<Endpoint> bucket = ends.computeIfAbsent(cell(cellIndex(p.x()), cellIndex(p.z())), ignored -> new ArrayList<>());
        if (!bucket.contains(end)) bucket.add(end);
    }

    private static void findJunctions(Map<Long, List<Endpoint>> ends, Node a, Node b, int layer, List<Split> splits) {
        // Provider ways can end on the middle of another centerline at a T-junction.
        final double tolerance = 0.125;
        double ax = a.point.x(), az = a.point.z(), dx = b.point.x() - ax, dz = b.point.z() - az;
        double length2 = dx * dx + dz * dz;
        if (length2 == 0) return;
        int x0 = cellIndex(Math.min(ax, b.point.x()) - tolerance), x1 = cellIndex(Math.max(ax, b.point.x()) + tolerance);
        int z0 = cellIndex(Math.min(az, b.point.z()) - tolerance), z1 = cellIndex(Math.max(az, b.point.z()) + tolerance);
        // Each edge fits in one 512-block tile, including both end faces and tolerance.
        if ((long)x1 - x0 > 34 || (long)z1 - z0 > 34) return;
        for (long x = x0; x <= x1; x++) {
            for (long z = z0; z <= z1; z++) {
                List<Endpoint> candidates = ends.get(cell((int)x, (int)z));
                if (candidates == null) continue;
                for (Endpoint candidate : candidates) {
                    if (candidate.node == a || candidate.node == b) continue;
                    // Only a structural way's real endpoint may join the surface.
                    if (layer != candidate.layer && layer != 0) continue;
                    RoadPoint p = candidate.node.point;
                    double t = Math.max(0, Math.min(1, ((p.x() - ax) * dx + (p.z() - az) * dz) / length2));
                    double ex = ax + t * dx - p.x(), ez = az + t * dz - p.z();
                    double ey = a.point.y() + t * (b.point.y() - a.point.y()) - p.y();
                    if (ex * ex + ez * ez <= tolerance * tolerance && Math.abs(ey) <= 1.0) {
                        splits.add(new Split(t, candidate.node));
                    }
                }
            }
        }
    }

    private static Snap nearest(Snap best, Road road, int i, double x, double y, double z, double maxSnap) {
        RoadPoint a = road.points().get(i - 1);
        RoadPoint b = road.points().get(i);
        double dx = b.x() - a.x(), dz = b.z() - a.z();
        double squared = dx * dx + dz * dz;
        if (squared == 0) return best;
        double t = Math.max(0, Math.min(1, ((x - a.x()) * dx + (z - a.z()) * dz) / squared));
        double px = a.x() + dx * t, py = a.y() + (b.y() - a.y()) * t, pz = a.z() + dz * t;
        double sx = px - x, sz = pz - z;
        double score = sx * sx + sz * sz;
        if (score > maxSnap * maxSnap) return best;
        if (Double.isFinite(y)) score += (py - y) * (py - y);
        if (best != null && best.score() <= score) return best;
        return new Snap(road, i, new RoadPoint(px, py, pz), t, score);
    }

    private static Route search(Node source, Node destination) {
        PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble(Step::priority));
        source.cost = 0;
        queue.add(new Step(source, 0, distance(source.point, destination.point)));
        while (!queue.isEmpty()) {
            Step step = queue.remove();
            Node node = step.node();
            if (step.cost() != node.cost) continue;
            if (node == destination) {
                List<RoadPoint> path = new ArrayList<>();
                for (Node n = node; n != null; n = n.previous) {
                    if (path.isEmpty() || !path.get(path.size() - 1).equals(n.point)) path.add(n.point);
                }
                Collections.reverse(path);
                return new Route(path, node.cost);
            }
            for (Node next : node.neighbors) {
                double cost = node.cost + distance(node.point, next.point);
                if (cost >= next.cost) continue;
                next.cost = cost;
                next.previous = node;
                queue.add(new Step(next, cost, cost + distance(next.point, destination.point)));
            }
        }
        return null;
    }

    private static double distance(RoadPoint a, RoadPoint b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return Math.sqrt(x * x + y * y + z * z);
    }
}
