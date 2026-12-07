package com.yucareux.tellusminimap.platform.neoforge1211.traffic;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Transfer native 0.7.5 simulation state at a graph replacement. The replacement is
 * prepared before publication; the old graph is never mutated. All migration runs
 * on the client thread. Reflection is limited to the version-pinned native ABI.
 */
final class TrafficContinuity {
    record Result(int previous, int retained) {}
    private record LaneKey(String road, int band, boolean reverse, List<?> points) {}
    private record ExitKey(LaneKey from, LaneKey to, List<?> points) {}
    private static Access access;

    static Result carry(Object oldNetwork, Object newNetwork) throws ReflectiveOperationException {
        if (access == null) access = new Access(oldNetwork.getClass());
        return access.transfer(oldNetwork, newNetwork);
    }

    private static final class Access {
        final Field simulation, graph, cars, lanes, groups, junctions, lane, next, road, roadId,
            path, pathPoints, band, reverse, exits, occupants, start, group, count, population, target,
            from, to, movePath, crossing, reservationCar, reservationMove, tail, id, model, position,
            turning, committed, removed, held, decisions, previous, current, render;
        final Field[] carState, poseState, clockState;
        final Field density, sequence;
        final Constructor<?> carConstructor, reservationConstructor;
        final Method selectExit, sink, progress, usable;
        Access(Class<?> network) throws ReflectiveOperationException {
            ClassLoader loader = network.getClassLoader();
            String prefix = network.getName().substring(0, network.getName().lastIndexOf('.') + 1);
            Class<?> sim = Class.forName(prefix + "TrafficSimulation", false, loader);
            Class<?> car = Class.forName(prefix + "TrafficSimulation$Car", false, loader);
            Class<?> reservation = Class.forName(prefix + "TrafficSimulation$Reservation", false, loader);
            Class<?> g = Class.forName(prefix + "TrafficLanes", false, loader);
            Class<?> l = Class.forName(prefix + "TrafficLanes$Lane", false, loader);
            Class<?> m = Class.forName(prefix + "TrafficLanes$Movement", false, loader);
            Class<?> j = Class.forName(prefix + "TrafficLanes$Junction", false, loader);
            Class<?> grp = Class.forName(prefix + "TrafficLanes$Group", false, loader);
            Class<?> p = Class.forName(prefix + "TrafficPath", false, loader);
            Class<?> pose = Class.forName(prefix + "TrafficPath$Pose", false, loader);
            Class<?> vehicle = Class.forName(prefix + "TrafficVehicle", false, loader);
            simulation = field(network,"simulation"); graph=field(sim,"graph"); cars=field(sim,"cars");
            lanes=field(g,"lanes"); groups=field(g,"groups"); junctions=field(g,"junctions");
            lane=field(car,"lane"); next=field(car,"next"); road=field(l,"road");
            roadId=field(road.getType(),"id"); path=field(l,"path"); pathPoints=field(p,"points");
            band=field(l,"band"); reverse=field(l,"reverse"); exits=field(l,"exits");
            occupants=field(l,"cars"); start=field(l,"start"); group=field(j,"group");
            count=field(grp,"count"); population=field(grp,"population"); target=field(grp,"target");
            from=field(m,"from"); to=field(m,"to"); movePath=field(m,"path"); crossing=field(j,"crossing");
            reservationCar=field(reservation,"car"); reservationMove=field(reservation,"move"); tail=field(reservation,"tailClearsAt");
            id=field(car,"id"); model=field(car,"vehicle"); position=field(car,"position");
            turning=field(car,"turning"); committed=field(car,"committed"); removed=field(car,"removed");
            held=field(car,"held"); decisions=field(car,"decisions"); previous=field(car,"previous");
            current=field(car,"current"); render=field(car,"render");
            carState=fields(car,"position","travelled","speed","brake","frontGap","leaderSpeed",
                "obstacleLimit","obstacleUntil","decisions","greenWait","strength");
            poseState=fields(pose,"x","y","z","fx","fz","slope");
            clockState=fields(sim,"last","acc","nextSupply","stopSetback");
            density=field(sim,"density"); sequence=field(sim,"sequence");
            carConstructor=constructor(car,long.class,vehicle,l,double.class);
            reservationConstructor=constructor(reservation,car,m,double.class);
            selectExit=method(car,"selectExit"); sink=method(car,"sink");
            progress=method(car,"progress"); usable=method(l,"usableBy",vehicle);
        }
        Result transfer(Object oldNetwork, Object newNetwork) throws ReflectiveOperationException {
            Object oldSim=simulation.get(oldNetwork), newSim=simulation.get(newNetwork);
            Object oldGraph=graph.get(oldSim), newGraph=graph.get(newSim);
            List<Object> oldCars=list(cars,oldSim), newCars=list(cars,newSim);
            if (!newCars.isEmpty()) throw new IllegalStateException("Target simulation must be empty");
            Map<LaneKey,Object> newLanes=new HashMap<>();
            Map<ExitKey,Object> newExits=new HashMap<>();
            Map<Object,LaneKey> keys=new IdentityHashMap<>();
            for(Object l:list(lanes,newGraph)) {
                LaneKey key=key(l,keys); newLanes.put(key,l);
                for(Object move:list(exits,l)) newExits.put(exitKey(move,keys),move);
            }
            Map<Object,Object> retained=new IdentityHashMap<>();
            for(Object old:oldCars) {
                if(removed.getBoolean(old)||held.getBoolean(old)) continue;
                Object l=newLanes.get(key(lane.get(old),keys));
                if(l==null || !((boolean)usable.invoke(l,model.get(old)))) continue;
                Object oldNext=next.get(old), newNext=oldNext==null?null:newExits.get(exitKey(oldNext,keys));
                boolean locked=turning.getBoolean(old)||committed.getBoolean(old);
                if(locked && newNext==null) continue; // Never map a committed turn to a different junction.
                Object car=carConstructor.newInstance(id.getLong(old),model.get(old),l,position.getDouble(old));
                copy(carState,old,car);
                if(newNext!=null) {
                    next.set(car,newNext); turning.setBoolean(car,turning.getBoolean(old));
                    committed.setBoolean(car,committed.getBoolean(old));
                } else {
                    // The old outgoing edge disappeared or a boundary became a junction.
                    selectExit.invoke(car);
                    if(next.get(car)==null && !((boolean)sink.invoke(car))) continue;
                }
                copy(poseState,previous.get(old),previous.get(car));
                copy(poseState,current.get(old),current.get(car));
                copy(poseState,render.get(old),render.get(car));
                retained.put(old,car); newCars.add(car); list(occupants,l).add(car);
                Object grp=group.get(start.get(l)); count.setInt(grp,count.getInt(grp)+1);
            }
            // The native step assumes lane occupants sorted by progress.
            for(Object l:list(lanes,newGraph)) {
                List<Object> list=list(occupants,l);
                Map<Object,Double> positions=new IdentityHashMap<>();
                for(Object car:list) positions.put(car,(double)progress.invoke(car));
                list.sort(Comparator.comparingDouble(positions::get));
            }
            for(Object j:((Map<?,?>)junctions.get(oldGraph)).values()) {
                for(Object reservation:list(crossing,j)) {
                    Object car=retained.get(reservationCar.get(reservation));
                    if(car==null) continue;
                    Object move=newExits.get(exitKey(reservationMove.get(reservation),keys));
                    if(move==null) continue;
                    Object dest=field(from.get(move).getClass(),"end").get(from.get(move));
                    list(crossing,dest).add(reservationConstructor.newInstance(car,move,tail.getDouble(reservation)));
                }
            }
            copy(clockState,oldSim,newSim);
            sequence.setLong(newSim,sequence.getLong(oldSim));
            // Preserve an initialized population, then let the normal half-second
            // replenish step fill new lanes instead of replacing every existing car.
            double scale=density.getDouble(oldSim);
            if(scale>0 && !retained.isEmpty()) {
                List<Object> all=list(groups,newGraph);
                double requested=0;
                for(Object grp:all) requested+=Math.max(1,population.getDouble(grp)*scale);
                double factor=Math.min(1,8192/Math.max(1,requested)), carry=.5;
                for(Object grp:all) {
                    carry+=Math.max(1,population.getDouble(grp)*scale)*factor;
                    int n=(int)carry; carry-=n; target.setInt(grp,n);
                }
                density.setDouble(newSim,scale);
            }
            return new Result(oldCars.size(),retained.size());
        }
        private LaneKey key(Object l,Map<Object,LaneKey> keys) throws ReflectiveOperationException {
            LaneKey k=keys.get(l);
            if(k==null) {
                k=new LaneKey((String)roadId.get(road.get(l)),band.getInt(l),reverse.getBoolean(l),points(path.get(l)));
                keys.put(l,k);
            }
            return k;
        }
        private ExitKey exitKey(Object move,Map<Object,LaneKey> keys) throws ReflectiveOperationException {
            return new ExitKey(key(from.get(move),keys),key(to.get(move),keys),points(movePath.get(move)));
        }
        private List<?> points(Object p) throws IllegalAccessException {
            return Arrays.asList((Object[])pathPoints.get(p));
        }
    }
    private static void copy(Field[] fields,Object old,Object next) throws IllegalAccessException {
        for(Field f:fields) f.set(next,f.get(old));
    }
    @SuppressWarnings("unchecked")
    private static List<Object> list(Field f,Object owner) throws IllegalAccessException {
        return (List<Object>)f.get(owner);
    }
    private static Field field(Class<?> c,String name) throws ReflectiveOperationException {
        Field f=c.getDeclaredField(name); f.setAccessible(true); return f;
    }
    private static Field[] fields(Class<?> c,String... names) throws ReflectiveOperationException {
        Field[] f=new Field[names.length];
        for(int i=0;i<names.length;i++) f[i]=field(c,names[i]);
        return f;
    }
    private static Method method(Class<?> c,String name,Class<?>... types) throws ReflectiveOperationException {
        Method m=c.getDeclaredMethod(name,types); m.setAccessible(true); return m;
    }
    private static Constructor<?> constructor(Class<?> c,Class<?>... types) throws ReflectiveOperationException {
        Constructor<?> m=c.getDeclaredConstructor(types); m.setAccessible(true); return m;
    }
    private TrafficContinuity() {}
}
