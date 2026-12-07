package com.yucareux.tellusminimap.platform.neoforge1211.traffic;

import com.yucareux.tellusminimap.common.road.Road;
import com.yucareux.tellusminimap.common.road.RoadPoint;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Isolated optional ABI of heishan_traffic 0.7.5. No editor exports are written. */
final class Traffic075 {
    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName("heishan.traffic." + name);
    }

    static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Constructor<?> ctor(Class<?> owner, Class<?>... parameters) throws ReflectiveOperationException {
        Constructor<?> ctor = owner.getDeclaredConstructor(parameters);
        ctor.setAccessible(true);
        return ctor;
    }

    private static MethodHandle method(Class<?> owner, String name, Class<?>... args) throws ReflectiveOperationException {
        Method m = owner.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return MethodHandles.lookup().unreflect(m);
    }

    final Class<?> client = type("TrafficClient"), network = type("TrafficNetwork"), point = type("TrafficNetwork$Point");
    final Class<?> settings = type("TrafficFiles$Settings"), standard = type("RoadStandard"), model = type("TrafficVehicle");
    final Object missingExport = field(network, "EMPTY").get(null);
    final Field depth = field(client, "drawDepth");
    final Field frameSeconds = field(client, "frameSeconds");
    final Field currentNetwork = field(client, "network"), options = field(client, "settings");
    final Field enabled = field(settings, "enabled"), percent = field(settings, "percent"), count = field(network, "roadCount");
    final Field standardNow = field(standard, "current"), left = field(standard, "left");
    private final Field simulation = field(network, "simulation"), cars = field(type("TrafficSimulation"), "cars");
    private final Field carPose = field(type("TrafficSimulation$Car"), "render"), strength = field(type("TrafficSimulation$Car"), "strength");
    private final Field poseX = field(type("TrafficPath$Pose"), "x"), poseZ = field(type("TrafficPath$Pose"), "z");
    private final Field pointX = field(point, "x"), pointZ = field(point, "z");
    private final Constructor<?> newPoint = ctor(point, double.class, double.class, double.class);
    private final Constructor<?> newRoad = ctor(type("TrafficNetwork$Road"), String.class, List.class, double.class,
        double.class, double.class, double.class, boolean.class, int.class, List.class, int.class);
    private final Constructor<?> newNetwork = ctor(network, List.class, List.class, Set.class, standard);
    private final MethodHandle visit = method(type("TrafficNetwork$Visitor"), "car", type("TrafficSimulation$Car"), double.class);
    private final MethodHandle draw = method(type("TrafficNetwork$Vehicles"), "car", double.class, double.class, double.class,
        double.class, double.class, double.class, double.class, float.class, model, boolean.class);
    private final Object[] palette = new Object[16];

    Traffic075() throws Throwable {
        MethodHandle street = method(model, "street", double.class);
        for (int i = 0; i < palette.length; i++) palette[i] = street.invoke((i + 0.5) / palette.length);
    }

    Object build(List<Road> input, Object roadStandard) throws ReflectiveOperationException {
        List<Object> routes = new ArrayList<>();
        for (Road road : input) {
            var profile = TrafficRoads.profile(road);
            if (profile == null) continue;
            List<Object> points = new ArrayList<>(road.points().size());
            for (RoadPoint p : road.points()) points.add(newPoint.newInstance(p.x(), p.y(), p.z()));
            int lanes = Math.clamp(road.lanes() / 2, 1, 4);
            routes.add(newRoad.newInstance(road.id(), points, road.width(), profile.speed() * .8, profile.speed(),
                profile.perKm(), false, lanes, List.of(), 0));
        }
        return newNetwork.newInstance(routes, List.of(), Set.of(), roadStandard);
    }

    void visitNear(Object net, Object camera, double far, Object visitor) throws Throwable {
        double x = pointX.getDouble(camera), z = pointZ.getDouble(camera), limit = Math.min(far, TrafficBridge.nearRange());
        for (Object car : (List<?>)cars.get(simulation.get(net))) {
            Object pose = carPose.get(car);
            double cx = poseX.getDouble(pose), cz = poseZ.getDouble(pose);
            double dx = cx - x, dz = cz - z, squares = dx * dx + dz * dz;
            if (squares <= limit * limit && strength.getFloat(car) > .005f && TrafficBridge.loaded(cx, cz)) {
                visit.invoke(visitor, car, Math.sqrt(squares));
            }
        }
    }

    void drawDistant(Object sink, TrafficRoads.Pose p, double surface, double distance) throws Throwable {
        draw.invoke(sink, p.x(), surface, p.z(), p.fx(), p.fz(), p.slope(), distance, 1f,
            palette[Math.floorMod(p.seed(), palette.length)], (p.seed() & 1) == 0);
    }
}
