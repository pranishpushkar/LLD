package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Minimise the caller's estimated wait; break ties by load, then by id for determinism. */
final class EtaDispatchPolicy implements DispatchPolicy {
    @Override
    public Optional<Elevator> choose(List<Elevator> cars, HallCall c) {
        return cars.stream().min(
                Comparator.<Elevator>comparingInt(e -> e.etaTicks(c.floor, c.direction))
                        .thenComparingInt(Elevator::pendingStops)
                        .thenComparingInt(e -> e.id));
    }
}
