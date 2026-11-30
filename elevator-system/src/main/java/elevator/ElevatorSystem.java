package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/*
 * Elevator system, L6 version.
 *
 * Design goals (state these up front in the interview):
 *   1. Optimise for passenger wait time (p50 and p95), not just distance.
 *   2. No request is ever lost: every hall call is tracked until it is served,
 *      including when an elevator fails mid-route.
 *   3. Simple, provably correct concurrency: one dispatcher thread owns all
 *      mutable state; every other thread only enqueues commands.
 *   4. Pluggable policy and observable behaviour (metrics, displays).
 */
public final class ElevatorSystem {
    static final int REBALANCE_EVERY = 5;   // ticks between reassignment passes
    static final int REASSIGN_GAIN = 4;     // hysteresis: only move a call if it saves this many ticks

    private final int minFloor, maxFloor;
    private final List<Elevator> elevators = new ArrayList<>();
    private final Queue<Runnable> inbox = new ConcurrentLinkedQueue<>();
    private final Map<Long, HallCall> openCalls = new LinkedHashMap<>();
    private final List<SystemListener> listeners = new CopyOnWriteArrayList<>();
    private final DispatchPolicy policy;
    private final boolean allowReassignment;
    private volatile long tick;
    private ScheduledExecutorService loop;

    public ElevatorSystem(int numElevators, int minFloor, int maxFloor,
                          DispatchPolicy policy, boolean allowReassignment) {
        if (numElevators < 1 || minFloor >= maxFloor) throw new IllegalArgumentException("bad config");
        this.minFloor = minFloor;
        this.maxFloor = maxFloor;
        this.policy = policy;
        this.allowReassignment = allowReassignment;
        for (int i = 1; i <= numElevators; i++) elevators.add(new Elevator(i, minFloor));
    }

    // ---------- Thread-safe API: any thread may call these; they only enqueue ----------

    public HallCall requestElevator(int floor, Direction dir) {
        validateFloor(floor);
        if (dir == Direction.IDLE
                || (floor == maxFloor && dir == Direction.UP)
                || (floor == minFloor && dir == Direction.DOWN)) {
            throw new IllegalArgumentException("Invalid direction " + dir + " at floor " + floor);
        }
        HallCall call = new HallCall(floor, dir, tick);
        inbox.add(() -> {
            openCalls.put(call.id, call);
            dispatch(call);
        });
        return call;
    }

    public void selectFloor(int elevatorId, int floor) {
        validateFloor(floor);
        Elevator e = elevator(elevatorId);
        inbox.add(() -> { if (e.inService()) e.addCarCall(floor); });
    }

    public void setMaintenance(int elevatorId, boolean on) {
        Elevator e = elevator(elevatorId);
        inbox.add(() -> {
            if (on) takeOutOfService(e);
            else returnToService(e);
        });
    }

    public void addListener(SystemListener l) { listeners.add(l); }

    public void start(long tickMillis) {
        loop = Executors.newSingleThreadScheduledExecutor();
        loop.scheduleAtFixedRate(this::tick, 0, tickMillis, TimeUnit.MILLISECONDS);
    }

    public void stop() { if (loop != null) loop.shutdown(); }

    // ---------- Dispatcher thread only ----------

    /** One step: apply queued commands, retry/rebalance calls, move every car. */
    void tick() {
        for (Runnable cmd; (cmd = inbox.poll()) != null; ) cmd.run();
        retryPending();
        if (allowReassignment && tick % REBALANCE_EVERY == 0) rebalance();
        for (Elevator e : elevators) {
            Arrival a = e.step();
            if (a != null) onArrival(a);
        }
        tick++;
    }

    private void dispatch(HallCall call) {
        List<Elevator> candidates = elevators.stream().filter(Elevator::inService).toList();
        Optional<Elevator> best = policy.choose(candidates, call);
        if (best.isEmpty()) {           // every car is down: keep it pending, retry each tick
            call.markPending();
            return;
        }
        assign(call, best.get());
    }

    private void assign(HallCall call, Elevator e) {
        e.addHallCall(call);
        call.markAssigned(e.id);
        listeners.forEach(l -> l.onCallAssigned(call, e.id));
    }

    private void retryPending() {
        for (HallCall c : openCalls.values()) {
            if (c.status() == CallStatus.PENDING) dispatch(c);
        }
    }

    /** Move a call to another car if conditions changed and it now arrives clearly sooner. */
    private void rebalance() {
        for (HallCall c : openCalls.values()) {
            if (c.status() != CallStatus.ASSIGNED) continue;
            Elevator current = elevator(c.elevatorId());
            int currentEta = current.etaTicks(c.floor, c.direction);
            Elevator better = null;
            int betterEta = currentEta - REASSIGN_GAIN;
            for (Elevator e : elevators) {
                if (e == current || !e.inService()) continue;
                int eta = e.etaTicks(c.floor, c.direction);
                if (eta < betterEta) { better = e; betterEta = eta; }
            }
            if (better != null) {
                current.removeHallCall(c);
                assign(c, better);
            }
        }
    }

    private void onArrival(Arrival a) {
        for (HallCall c : a.servedCalls()) {
            c.markServed(tick);
            openCalls.remove(c.id);
            listeners.forEach(l -> l.onCallServed(c));
        }
        listeners.forEach(l -> l.onArrived(a));
    }

    private void takeOutOfService(Elevator e) {
        if (!e.inService()) return;
        List<HallCall> orphaned = e.takeOutOfService();
        listeners.forEach(l -> l.onModeChanged(e.id, ElevatorMode.MAINTENANCE));
        for (HallCall c : orphaned) dispatch(c);
    }

    private void returnToService(Elevator e) {
        if (e.inService()) return;
        e.returnToService();
        listeners.forEach(l -> l.onModeChanged(e.id, ElevatorMode.IN_SERVICE));
        retryPending();
    }

    // ---------- Helpers / read-only views ----------

    private Elevator elevator(int id) {
        if (id < 1 || id > elevators.size()) throw new IllegalArgumentException("No elevator " + id);
        return elevators.get(id - 1);
    }

    private void validateFloor(int floor) {
        if (floor < minFloor || floor > maxFloor) throw new IllegalArgumentException("Invalid floor " + floor);
    }

    int openCallCount() { return openCalls.size(); }
    long currentTick() { return tick; }
    List<Elevator> elevators() { return Collections.unmodifiableList(elevators); }
    int minFloor() { return minFloor; }
    int maxFloor() { return maxFloor; }

    // ---------- Demo: morning-rush traffic with a car failing mid-run ----------

    public static void main(String[] args) {
        ElevatorSystem sys = new ElevatorSystem(4, 0, 30, new EtaDispatchPolicy(), true);
        WaitTimeMetrics metrics = new WaitTimeMetrics();
        sys.addListener(metrics);
        Random rnd = new Random(42);

        // When a rider boards, they press a destination consistent with their direction.
        sys.addListener(new SystemListener() {
            @Override public void onCallServed(HallCall c) {
                int dest = c.direction == Direction.UP
                        ? c.floor + 1 + rnd.nextInt(sys.maxFloor() - c.floor)
                        : sys.minFloor() + rnd.nextInt(c.floor - sys.minFloor());
                sys.selectFloor(c.elevatorId(), dest);
            }
            @Override public void onModeChanged(int id, ElevatorMode mode) {
                System.out.printf("t=%d  E%d -> %s%n", sys.currentTick(), id, mode);
            }
        });

        int generated = 0;
        for (int t = 0; t < 1000; t++) {
            if (t == 200) sys.setMaintenance(2, true);
            if (t == 500) sys.setMaintenance(2, false);
            if (rnd.nextDouble() < 0.3) {
                generated++;
                if (rnd.nextDouble() < 0.5) {
                    sys.requestElevator(0, Direction.UP);          // lobby rush
                } else {
                    int f = 1 + rnd.nextInt(30);
                    Direction d = (f == 30 || rnd.nextBoolean()) ? Direction.DOWN : Direction.UP;
                    sys.requestElevator(f, d);
                }
            }
            sys.tick();
        }
        while (sys.openCallCount() > 0) sys.tick();   // drain

        System.out.printf("Calls generated: %d, served: %d%n", generated, metrics.count());
        System.out.printf("Wait (ticks)  p50=%d  p95=%d  max=%d%n",
                metrics.percentile(50), metrics.percentile(95), metrics.max());
    }
}
