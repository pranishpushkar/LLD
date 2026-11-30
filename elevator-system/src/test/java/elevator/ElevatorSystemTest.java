package elevator;

import java.util.*;
import java.util.function.BooleanSupplier;

/** Dependency-free test runner (swap for JUnit in a real project). */
public class ElevatorSystemTest {
    private static int passed, failed;

    public static void main(String[] args) {
        run("hall call in the opposite direction is skipped on the way up", ElevatorSystemTest::directionAwareSkip);
        run("call at the car's current floor is served immediately", ElevatorSystemTest::sameFloorImmediate);
        run("back-to-back calls are spread across idle cars", ElevatorSystemTest::backToBackCallsSpread);
        run("car call is served", ElevatorSystemTest::carCallServed);
        run("maintenance reassigns the car's hall calls", ElevatorSystemTest::maintenanceReassigns);
        run("call stays PENDING while every car is down, then is served", ElevatorSystemTest::pendingWhenAllDown);
        run("rebalance moves a call when its car gets slower", ElevatorSystemTest::rebalanceMovesCall);
        run("invalid input is rejected", ElevatorSystemTest::invalidInput);
        run("load test: every call served, bounded wait", ElevatorSystemTest::loadTest);

        System.out.printf("%n%d passed, %d failed%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------

    static void directionAwareSkip() {
        ElevatorSystem s = system(1, 10, false);
        List<Integer> stops = recordStops(s, 1);
        HallCall up5 = s.requestElevator(5, Direction.UP);
        HallCall down3 = s.requestElevator(3, Direction.DOWN);
        runUntil(s, () -> up5.status() == CallStatus.SERVED && down3.status() == CallStatus.SERVED, 100);
        check(stops.equals(List.of(5, 3)), "expected stops [5, 3] but got " + stops);
    }

    static void sameFloorImmediate() {
        ElevatorSystem s = system(1, 10, false);
        HallCall c = s.requestElevator(0, Direction.UP);
        s.tick();
        check(c.status() == CallStatus.SERVED, "not served: " + c);
        check(c.waitTicks() == 0, "wait should be 0, was " + c.waitTicks());
    }

    static void backToBackCallsSpread() {
        ElevatorSystem s = system(2, 10, false);
        HallCall a = s.requestElevator(10, Direction.DOWN);
        HallCall b = s.requestElevator(9, Direction.DOWN);
        s.tick();
        check(a.elevatorId() != b.elevatorId(), "both calls went to E" + a.elevatorId());
    }

    static void carCallServed() {
        ElevatorSystem s = system(1, 10, false);
        List<Integer> stops = recordStops(s, 1);
        s.selectFloor(1, 6);
        runUntil(s, () -> stops.contains(6), 50);
    }

    static void maintenanceReassigns() {
        ElevatorSystem s = system(2, 10, false);
        HallCall c = s.requestElevator(8, Direction.UP);
        s.tick();
        check(c.elevatorId() == 1, "expected initial assignment to E1, got E" + c.elevatorId());
        s.setMaintenance(1, true);
        runUntil(s, () -> c.status() == CallStatus.SERVED, 100);
        check(c.elevatorId() == 2, "expected E2 to serve after failover, got E" + c.elevatorId());
    }

    static void pendingWhenAllDown() {
        ElevatorSystem s = system(1, 10, false);
        s.setMaintenance(1, true);
        s.tick();
        HallCall c = s.requestElevator(4, Direction.DOWN);
        for (int i = 0; i < 5; i++) s.tick();
        check(c.status() == CallStatus.PENDING, "expected PENDING, got " + c.status());
        s.setMaintenance(1, false);
        runUntil(s, () -> c.status() == CallStatus.SERVED, 100);
    }

    static void rebalanceMovesCall() {
        ElevatorSystem s = system(2, 20, true);
        List<Integer> e1Stops = recordStops(s, 1);
        HallCall c = s.requestElevator(12, Direction.DOWN);  // tie -> E1
        s.selectFloor(1, 20);                                 // E1 must now go to 20 first
        s.tick();                                             // rebalance runs on tick 0
        check(c.elevatorId() == 2, "expected reassignment to E2, got E" + c.elevatorId());
        runUntil(s, () -> c.status() == CallStatus.SERVED && s.openCallCount() == 0, 200);
        for (int i = 0; i < 60; i++) s.tick();
        check(!e1Stops.contains(12), "E1 still stopped at 12 after the call moved: " + e1Stops);
    }

    static void invalidInput() {
        ElevatorSystem s = system(1, 10, false);
        expectThrows(() -> s.requestElevator(11, Direction.UP));
        expectThrows(() -> s.requestElevator(10, Direction.UP));
        expectThrows(() -> s.requestElevator(0, Direction.DOWN));
        expectThrows(() -> s.requestElevator(5, Direction.IDLE));
        expectThrows(() -> s.selectFloor(2, 5));
    }

    static void loadTest() {
        ElevatorSystem s = system(4, 30, true);
        WaitTimeMetrics m = new WaitTimeMetrics();
        s.addListener(m);
        Random rnd = new Random(7);
        List<HallCall> all = new ArrayList<>();
        for (int t = 0; t < 3000; t++) {
            if (t == 1000) s.setMaintenance(3, true);
            if (t == 2000) s.setMaintenance(3, false);
            if (rnd.nextDouble() < 0.4) {
                int f = rnd.nextInt(31);
                Direction d = f == 0 ? Direction.UP : f == 30 ? Direction.DOWN
                        : rnd.nextBoolean() ? Direction.UP : Direction.DOWN;
                all.add(s.requestElevator(f, d));
            }
            s.tick();
        }
        runUntil(s, () -> s.openCallCount() == 0, 2000);
        for (HallCall c : all) check(c.status() == CallStatus.SERVED, "unserved: " + c);
        System.out.printf("      %d calls  p50=%d  p95=%d  max=%d ticks%n",
                m.count(), m.percentile(50), m.percentile(95), m.max());
        check(m.max() < 400, "max wait regressed: " + m.max());
    }

    // ------------------------------------------------------------------

    static ElevatorSystem system(int cars, int topFloor, boolean reassign) {
        return new ElevatorSystem(cars, 0, topFloor, new EtaDispatchPolicy(), reassign);
    }

    static List<Integer> recordStops(ElevatorSystem s, int elevatorId) {
        List<Integer> stops = new ArrayList<>();
        s.addListener(new SystemListener() {
            @Override public void onArrived(Arrival a) {
                if (a.elevatorId() == elevatorId) stops.add(a.floor());
            }
        });
        return stops;
    }

    static void runUntil(ElevatorSystem s, BooleanSupplier done, int maxTicks) {
        for (int i = 0; i < maxTicks && !done.getAsBoolean(); i++) s.tick();
        check(done.getAsBoolean(), "condition not met within " + maxTicks + " ticks");
    }

    static void expectThrows(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("expected IllegalArgumentException");
    }

    static void check(boolean cond, String msg) { if (!cond) throw new AssertionError(msg); }

    static void run(String name, Runnable test) {
        try {
            test.run();
            passed++;
            System.out.println("PASS  " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL  " + name + " -> " + t.getMessage());
        }
    }
}
