package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** One car. Not thread-safe by design: only the dispatcher thread touches it. */
final class Elevator {
    static final int DOOR_TICKS = 2;   // ticks the doors stay open at each stop

    final int id;
    private final Route route;
    private ElevatorMode mode = ElevatorMode.IN_SERVICE;
    private int dwell;
    private final Map<Integer, List<HallCall>> upCalls = new HashMap<>();
    private final Map<Integer, List<HallCall>> downCalls = new HashMap<>();
    private final Set<Integer> carCalls = new HashSet<>();

    Elevator(int id, int startFloor) {
        this.id = id;
        this.route = new Route(startFloor);
    }

    void addHallCall(HallCall c) {
        calls(c.direction).computeIfAbsent(c.floor, k -> new ArrayList<>()).add(c);
        route.add(c.floor, c.direction);
    }

    void removeHallCall(HallCall c) {
        List<HallCall> list = calls(c.direction).get(c.floor);
        if (list == null || !list.remove(c)) return;
        if (list.isEmpty()) {
            calls(c.direction).remove(c.floor);
            if (!carCalls.contains(c.floor)) route.removeStop(c.floor, c.direction);
        }
    }

    void addCarCall(int floor) {
        carCalls.add(floor);
        route.addCar(floor);
    }

    /** Advance one tick. Returns an Arrival if the car stopped and opened its doors. */
    Arrival step() {
        if (mode == ElevatorMode.MAINTENANCE) return null;
        if (dwell > 0) { dwell--; return null; }

        Integer target = route.nextTarget();
        if (target == null) return null;
        route.moveToward(target);
        if (route.floor() != target) return null;

        int f = route.floor();
        Direction served = route.serveCurrentFloor();
        List<HallCall> done = calls(served).remove(f);
        if (done == null) done = List.of();
        // Riders getting off here: drop a duplicate stop left in the other sweep.
        if (carCalls.remove(f) && !calls(served.opposite()).containsKey(f)) {
            route.removeStop(f, served.opposite());
        }
        dwell = DOOR_TICKS;
        return new Arrival(id, f, served, done);
    }

    /**
     * Estimated ticks until this car would pick up a caller at (floor, dir),
     * found by simulating its current route with that stop added.
     * Cost is O(stops), which is fine for tens of stops per car.
     */
    int etaTicks(int floor, Direction dir) {
        Route sim = route.copy();
        sim.add(floor, dir);
        int ticks = dwell;
        for (int guard = 0; guard < 10_000; guard++) {
            Integer t = sim.nextTarget();
            if (t == null) return Integer.MAX_VALUE;
            ticks += Math.abs(t - sim.floor());
            sim.jumpTo(t);
            Direction served = sim.serveCurrentFloor();
            if (t == floor && served == dir) return ticks;
            ticks += DOOR_TICKS;
        }
        return Integer.MAX_VALUE;
    }

    /** Take the car out of service and hand back every hall call it owed, so none are lost. */
    List<HallCall> takeOutOfService() {
        mode = ElevatorMode.MAINTENANCE;
        List<HallCall> orphaned = new ArrayList<>();
        upCalls.values().forEach(orphaned::addAll);
        downCalls.values().forEach(orphaned::addAll);
        upCalls.clear();
        downCalls.clear();
        carCalls.clear();   // real system: drive to nearest floor and release riders first
        route.clear();
        dwell = 0;
        return orphaned;
    }

    void returnToService() { mode = ElevatorMode.IN_SERVICE; }

    boolean inService() { return mode == ElevatorMode.IN_SERVICE; }
    int pendingStops() { return route.size(); }
    int floor() { return route.floor(); }
    Direction direction() { return route.direction(); }

    private Map<Integer, List<HallCall>> calls(Direction d) {
        return d == Direction.UP ? upCalls : downCalls;
    }

    @Override public String toString() {
        return "E" + id + "[floor=" + floor() + ", " + direction() + ", " + mode + ", stops=" + pendingStops() + "]";
    }
}
