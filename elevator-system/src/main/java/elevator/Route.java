package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure scheduling state: where the car is, which way it is committed, and its stops.
 * Kept separate from Elevator so it can be copied cheaply to simulate an ETA.
 */
final class Route {
    private int floor;
    private Direction dir = Direction.IDLE;
    private final TreeSet<Integer> up = new TreeSet<>();    // served while moving UP
    private final TreeSet<Integer> down = new TreeSet<>();  // served while moving DOWN

    Route(int floor) { this.floor = floor; }

    Route copy() {
        Route r = new Route(floor);
        r.dir = dir;
        r.up.addAll(up);
        r.down.addAll(down);
        return r;
    }

    int floor() { return floor; }
    Direction direction() { return dir; }
    boolean isEmpty() { return up.isEmpty() && down.isEmpty(); }
    int size() { return up.size() + down.size(); }

    /** Hall call: the caller told us which way they want to go. */
    void add(int f, Direction wanted) {
        (wanted == Direction.UP ? up : down).add(f);
        if (dir == Direction.IDLE) commit();   // commit immediately, not on the next tick
    }

    /** Car call: direction is implied by where the car is now. */
    void addCar(int f) {
        if (f > floor) up.add(f);
        else if (f < floor) down.add(f);
        else (dir == Direction.DOWN ? down : up).add(f);
        if (dir == Direction.IDLE) commit();
    }

    void removeStop(int f, Direction d) { (d == Direction.UP ? up : down).remove(f); }

    void clear() { up.clear(); down.clear(); dir = Direction.IDLE; }

    /** Next floor to head for; flips direction at the end of a sweep. Null if no stops. */
    Integer nextTarget() {
        if (isEmpty()) { dir = Direction.IDLE; return null; }
        if (dir == Direction.IDLE) commit();
        Integer t = look(dir);
        if (t == null) { dir = dir.opposite(); t = look(dir); }
        return t;
    }

    void moveToward(int target) {
        if (target > floor) floor++;
        else if (target < floor) floor--;
    }

    void jumpTo(int f) { floor = f; }   // used only by ETA simulation

    /** Remove the stop at the current floor; returns the direction of travel it serves. */
    Direction serveCurrentFloor() {
        if (dir == Direction.UP) {
            if (up.remove(floor)) return Direction.UP;
            down.remove(floor);              // turnaround stop: highest DOWN caller
            dir = Direction.DOWN;
            return Direction.DOWN;
        }
        if (down.remove(floor)) return Direction.DOWN;
        up.remove(floor);                    // turnaround stop: lowest UP caller
        dir = Direction.UP;
        return Direction.UP;
    }

    private Integer look(Direction d) {
        if (d == Direction.UP) {
            Integer t = up.ceiling(floor);
            if (t != null) return t;
            return (!down.isEmpty() && down.last() >= floor) ? down.last() : null;
        }
        Integer t = down.floor(floor);
        if (t != null) return t;
        return (!up.isEmpty() && up.first() <= floor) ? up.first() : null;
    }

    /** From idle, commit toward the nearest stop. */
    private void commit() {
        Integer best = null;
        for (Integer s : new Integer[]{up.ceiling(floor), up.floor(floor), down.ceiling(floor), down.floor(floor)}) {
            if (s != null && (best == null || Math.abs(s - floor) < Math.abs(best - floor))) best = s;
        }
        if (best == null) return;
        if (best > floor) dir = Direction.UP;
        else if (best < floor) dir = Direction.DOWN;
        else dir = up.contains(best) ? Direction.UP : Direction.DOWN;
    }
}
