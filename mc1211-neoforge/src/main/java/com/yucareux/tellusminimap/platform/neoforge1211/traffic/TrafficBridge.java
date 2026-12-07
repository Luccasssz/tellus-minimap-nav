package com.yucareux.tellusminimap.platform.neoforge1211.traffic;

import com.mojang.logging.LogUtils;
import com.yucareux.tellusminimap.common.road.ClientRoadTiles;
import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadTile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

/** Called only by optional client mixins. All published state belongs to the current ClientLevel. */
public final class TrafficBridge {
    static final Logger LOG = LogUtils.getLogger();
    private static Traffic075 api;
    private static volatile Boolean compatible, dhCompatible;
    private static boolean failed;
    private static Session session;
    private TrafficBridge() {}

    private static boolean version(String mod, String version) {
        return ModList.get().getModContainerById(mod)
            .map(c -> version.equals(c.getModInfo().getVersion().toString())).orElse(false);
    }

    static boolean acceptsDh() { return active() && !failed && supportsRoadColumns(); }

    static boolean supportsRoadColumns() {
        if (compatible == null) compatible = version("heishan_traffic", "0.7.5");
        if (!compatible) return false;
        if (dhCompatible == null) dhCompatible = version("distanthorizons", "3.3.4-tellus.1");
        return dhCompatible;
    }

    public static void tick(Object client) {
        if (failed) return;
        if (compatible == null) compatible = version("heishan_traffic", "0.7.5");
        if (!compatible) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            if (session != null && (mc.level != session.world || !ClientRoadTiles.available())) release();
            if (mc.level == null || mc.player == null || mc.level.dimension() != Level.OVERWORLD || !ClientRoadTiles.available()) return;
            if (api == null) api = new Traffic075();
            Object live = api.currentNetwork.get(client);
            // The traffic mod remains authoritative when its file watcher installs a user network.
            if (session != null && live != session.installed) release();
            if (session == null) {
                if (api.count.getInt(live) > 0) return;
                session = new Session(client, mc.level, live);
            }
            session.tick(mc);
        } catch (Throwable e) {
            fail(e);
        }
    }

    public static void afterFileCheck(Object client) {
        // In 0.7.5 every failed-to-find-export poll writes EMPTY, even when nothing changed.
        // Keep the same simulation and vehicle identities between those polls.
        if (!active() || client != session.client) return;
        try {
            if (api.currentNetwork.get(client) == api.missingExport) api.currentNetwork.set(client, session.installed);
        } catch (ReflectiveOperationException e) { fail(e); }
    }

    public static void disconnect() {
        try { release(); } catch (ReflectiveOperationException e) { LOG.warn("Could not detach generated traffic", e); }
    }

    private static void release() throws ReflectiveOperationException {
        Session old = session;
        session = null;
        DhCoverage.clear();
        if (old != null && api.currentNetwork.get(old.client) == old.installed) {
            api.currentNetwork.set(old.client, old.original);
        }
    }

    private static void fail(Throwable e) {
        if (e instanceof VirtualMachineError fatal) throw fatal;
        failed = true;
        disconnect();
        LOG.warn("Disabling Tellus traffic integration after a compatibility error", e);
    }

    static int nearRange() {
        return Math.clamp(Minecraft.getInstance().options.getEffectiveRenderDistance() * 16 - 16, 16, 384);
    }

    static boolean loaded(double x, double z) {
        return session.world.hasChunk((int)Math.floor(x) >> 4, (int)Math.floor(z) >> 4);
    }

    private static boolean active() {
        return session != null && session.world == Minecraft.getInstance().level && ClientRoadTiles.available();
    }

    /** -1 leaves the native result in place. File-less multiplayer is enabled only for our generated network. */
    public static int canDraw(Object client) {
        if (!active() || session.client != client || session.installed == session.original) return -1;
        try {
            if (api.currentNetwork.get(client) != session.installed) return -1;
            Object options = api.options.get(client);
            return api.enabled.getBoolean(options) && api.percent.getInt(options) > 0 ? 1 : 0;
        } catch (ReflectiveOperationException e) { fail(e); return -1; }
    }

    public static double range(Object client, double original) {
        if (!active() || session.client != client || session.installed == session.original) return original;
        try {
            // The lamp pass can also run without DH's projection/depth for this frame.
            return api.depth.get(client) != null ? Math.max(nearRange(), DhCoverage.radius()) : nearRange();
        } catch (ReflectiveOperationException e) { fail(e); return original; }
    }

    public static boolean visit(Object network, Object camera, double far, Object visitor) {
        if (!active() || session.installed != network || session.original == network) return false;
        try { api.visitNear(network, camera, far, visitor); }
        catch (Throwable e) { fail(e); }
        return true;
    }

    public static void distant(Object network, double far, Object sink) {
        if (!active() || session.installed != network || session.original == network) return;
        int coverageRange = DhCoverage.radius();
        if (coverageRange <= 0) return;
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double max = Math.min(far, coverageRange), near = nearRange();
        try {
            var emitted = session.emitted;
            emitted.clear();
            double seconds = session.frameSeconds();
            for (int b=0; b<session.poses.size(); b++) {
                for (var selected : session.poses.get(b)) {
                    Motion motion = session.motions.get(b).get(selected.seed());
                    var p = motion == null ? selected : motion.path.sample(motion.index, seconds, motion.left);
                    if (p == null) continue;
                    double distance = Math.hypot(p.x() - camera.x, p.z() - camera.z);
                    if (!TrafficRoads.distantRange(distance, near, max)) continue;
                    double surface = DhCoverage.surface(p);
                    if (Double.isFinite(surface) && emitted.add(p.seed())) {
                        api.drawDistant(sink, p, surface, distance);
                        session.farthestSubmitted = Math.max(session.farthestSubmitted, distance);
                        if (distance > 3500 && !session.reportedFar) {
                            session.reportedFar = true;
                            LOG.info("Submitted a Tellus traffic vehicle on the DH road surface at {} blocks", Math.round(distance));
                        }
                    }
                }
            }
        } catch (Throwable e) { fail(e); }
    }

    private record Ranked(Road road, double distance) {}
    private record Compiled(Object network, List<Road> roads, Object standard) {}
    private record Paths(RoadTile tile, List<TrafficRoads.Path> paths) {}
    private record Motion(TrafficRoads.Path path, int index, boolean left) {}

    private static final class Session {
        final Object client, original;
        final ClientLevel world;
        Object installed, roadStandard;
        int ticks, nearRebuilds, carriedCars, discardedCars;
        int lastNearBuild = -100, candidateSince;
        double anchorX=Double.NaN, anchorZ=Double.NaN;
        List<Road> candidate = List.of();
        Object candidateStandard;
        boolean reportedNear, reportedFar;
        List<Road> nearRoads = List.of();
        List<TrafficRoads.Tile> selection = List.of();
        final Map<Long, Paths> pathCache = new LinkedHashMap<>();
        final List<Map<Long, Motion>> motions = List.of(new HashMap<>(), new HashMap<>(), new HashMap<>());
        double frameSeconds() throws IllegalAccessException { return api.frameSeconds.getDouble(client); }
        double farthestSubmitted;
        final List<List<TrafficRoads.Pose>> poses = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        final List<TrafficRoads.PoseBudget> budgets = java.util.Arrays.stream(TrafficRoads.POSE_BUDGET)
            .mapToObj(TrafficRoads.PoseBudget::new).toList();
        final it.unimi.dsi.fastutil.longs.LongOpenHashSet emitted = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        CompletableFuture<Compiled> building;

        Session(Object client, ClientLevel world, Object original) throws ReflectiveOperationException {
            this.client = client;
            this.world = world;
            this.original = original;
            roadStandard = api.standardNow.get(null);
            installed = api.build(List.of(), roadStandard);
            api.currentNetwork.set(client, installed);
        }

        void tick(Minecraft mc) throws ReflectiveOperationException {
            if (building != null && building.isDone()) {
                Compiled result = building.join();
                // The build is off-thread, but publication and state transfer are on the client thread.
                TrafficContinuity.Result kept = TrafficContinuity.carry(installed, result.network);
                nearRebuilds++;
                carriedCars += kept.retained();
                discardedCars += kept.previous() - kept.retained();
                installed = result.network;
                nearRoads = result.roads;
                lastNearBuild = ticks;
                roadStandard = result.standard;
                api.currentNetwork.set(client, installed);
                if (!reportedNear && !nearRoads.isEmpty()) {
                    reportedNear = true;
                    LOG.info("Installed {} generated Tellus roads into Distant Traffic 0.7.5", nearRoads.size());
                }
                building = null;
            }
            Object options = api.options.get(client);
            int density = api.enabled.getBoolean(options) ? api.percent.getInt(options) : 0;
            if (density <= 0) { poses.forEach(List::clear); return; }
            var camera = mc.gameRenderer.getMainCamera();
            var pos = camera.getPosition();
            if (ticks % 10 == 0) {
                // Keep the native network centered on a stable anchor rather than ranking its
                // roads against the moving camera every half second.
                if (!Double.isFinite(anchorX) || Math.abs(pos.x-anchorX)>256 || Math.abs(pos.z-anchorZ)>256) {
                    anchorX=pos.x;
                    anchorZ=pos.z;
                }
                selection = TrafficRoads.selectTiles(pos.x, pos.z, camera.getYRot(), DhCoverage.radius());
                updatePaths(anchorX, anchorZ);
            }
            int range = DhCoverage.radius();
            if (range > 0) {
                boolean left = api.left.getBoolean(roadStandard);
                for (int band = 0; band < 3; band++) {
                    if (ticks % TrafficRoads.UPDATE_TICKS[band] == 0) {
                        sampleBand(band, frameSeconds(), pos.x, pos.z, range, density, left);
                    }
                }
            }
            if (ticks % 200 == 0) LOG.info("Tellus traffic: near rebuilds={}, retained={}, retired={}, selected tiles={}, loaded tiles={}, DH radius={}, farthest submitted={}", nearRebuilds, carriedCars, discardedCars, selection.size(), pathCache.size(), DhCoverage.radius(), Math.round(farthestSubmitted));
            ticks++;
        }

        void updatePaths(double cx, double cz) throws ReflectiveOperationException {
            Map<Long, RoadTile> available = new HashMap<>();
            for (RoadTile t : ClientRoadTiles.snapshot()) available.put(DhCoverage.key(t.tileX(), t.tileZ()), t);
            Map<Long, Paths> next = new LinkedHashMap<>();
            List<Ranked> nearby = new ArrayList<>();
            for (var selected : selection) {
                long key = DhCoverage.key(selected.x(), selected.z());
                RoadTile t = available.get(key);
                ClientRoadTiles.requestBackground(selected.x(), selected.z());
                if (t == null) continue;
                Paths entry = pathCache.get(key);
                if (entry == null || entry.tile != t) {
                    // Dense vector tiles may contain thousands of short service roads.
                    // Class priority and a stable hash keep the sample bounded and deterministic.
                    var paths = t.roads().stream().filter(r -> TrafficRoads.profile(r) != null)
                        .sorted(Comparator.<Road>comparingDouble(r -> -TrafficRoads.profile(r).speed())
                            .thenComparingLong(r -> TrafficRoads.mix(r.id().hashCode())))
                        .limit(96).map(r -> new TrafficRoads.Path(r, t.maxDhRoadDetail())).toList();
                    entry = new Paths(t, paths);
                }
                next.put(key, entry);
                if (selected.tier() == 0) {
                    for (var p : entry.paths) {
                        double distance = nearest(p.road, cx, cz);
                        if (distance <= nearRange() + 256) nearby.add(new Ranked(p.road, distance));
                    }
                }
            }
            pathCache.clear();
            pathCache.putAll(next);
            if (building != null) return;
            nearby.sort(Comparator.comparingDouble(Ranked::distance));
            List<Road> input = new ArrayList<>();
            int points = 0;
            for (var n : nearby) {
                if (input.size() >= 160) break;
                if (points + n.road.points().size() > 4096) continue;
                points += n.road.points().size();
                input.add(n.road);
            }
            input.sort(Comparator.comparing(Road::id));
            Object standard = api.standardNow.get(null);
            if (input.equals(nearRoads) && Objects.equals(standard, roadStandard)) {
                candidate = input; candidateStandard = standard; candidateSince = ticks;
                return;
            }
            // Coalesce arrivals of several tiles into a single graph rebuild. Do not
            // discard a live graph just because a requested tile has not arrived yet.
            if (input.isEmpty() && !nearRoads.isEmpty()) return;
            if (!input.equals(candidate) || !Objects.equals(standard,candidateStandard)) {
                candidate = List.copyOf(input); candidateStandard=standard; candidateSince=ticks;
            }
            if (!nearRoads.isEmpty() && ticks-lastNearBuild<60) return;
            if (!nearRoads.isEmpty() && ticks-candidateSince<20 && ticks-lastNearBuild<120) return;
            building = CompletableFuture.supplyAsync(() -> {
                try { return new Compiled(api.build(input, standard), input, standard); }
                catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            });
        }

        private static double nearest(Road road, double x, double z) {
            double best = Double.POSITIVE_INFINITY;
            for (int i = 1; i < road.points().size(); i++) {
                var a = road.points().get(i - 1);
                var b = road.points().get(i);
                double dx = b.x() - a.x(), dz = b.z() - a.z();
                double t = Math.clamp(((x - a.x()) * dx + (z - a.z()) * dz) / Math.max(1e-8, dx * dx + dz * dz), 0, 1);
                best = Math.min(best, Math.hypot(a.x() + t * dx - x, a.z() + t * dz - z));
            }
            return best;
        }

        void sampleBand(int band, double seconds, double cx, double cz, int range, int density, boolean left) {
            var out = poses.get(band);
            out.clear();
            var motionMap = motions.get(band);
            motionMap.clear();
            double min = band == 0 ? nearRange() : band == 1 ? 1536 : 4096;
            double max = Math.min(range, band == 0 ? 1536 : band == 1 ? 4096 : TrafficRoads.MAX_DISTANCE);
            if (max <= min) return;
            var budget = budgets.get(band);
            budget.reset();
            tileLoop: for (var entry : pathCache.values()) {
                double x0 = (double)entry.tile.tileX() * RoadTile.SIZE - cx, z0 = (double)entry.tile.tileZ() * RoadTile.SIZE - cz;
                double x1 = x0 + RoadTile.SIZE, z1 = z0 + RoadTile.SIZE;
                double closest = Math.hypot(Math.max(0, Math.max(x0, -x1)), Math.max(0, Math.max(z0, -z1)));
                double farthest = Math.hypot(Math.max(Math.abs(x0), Math.abs(x1)), Math.max(Math.abs(z0), Math.abs(z1)));
                if (closest > max || farthest <= min) continue;
                int firstSlice = TrafficRoads.radialSlice(band + 1, closest, range);
                if (firstSlice == TrafficRoads.radialSlice(band + 1, farthest, range) && !budget.wants(firstSlice)) continue;
                for (var path : entry.paths) {
                    double center = Math.hypot(path.centerX - cx, path.centerZ - cz);
                    // A clipped segment is entirely inside its 512-block tile.
                    if (center + 725 < min || center - 725 > max) continue;
                    for (int i = 0; i < path.count; i++) {
                        long hash = TrafficRoads.mix(path.seed + i);
                        double keep = Math.min(1, density / (100.0 * (1 << band)));
                        if (TrafficRoads.unit(hash) >= keep) continue;
                        var p = path.sample(i, seconds, left);
                        if (p == null) continue;
                        double distance = Math.hypot(p.x() - cx, p.z() - cz);
                        if (!TrafficRoads.distantRange(distance, min, max)) continue;
                        int slice = TrafficRoads.radialSlice(band + 1, distance, range);
                        if (budget.wants(slice) && Double.isFinite(DhCoverage.surface(p))) {
                            // Remember the trajectory, not merely the tick's frozen position.
                            motionMap.put(p.seed(), new Motion(path, i, left));
                            if (budget.add(slice, p)) break tileLoop;
                        }
                    }
                }
            }
            budget.finish(out);
            var ids = new HashSet<Long>();
            for (var p : out) ids.add(p.seed());
            motionMap.keySet().retainAll(ids);
        }
    }
}
