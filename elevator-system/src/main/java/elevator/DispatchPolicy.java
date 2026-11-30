package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

interface DispatchPolicy {
    Optional<Elevator> choose(List<Elevator> inService, HallCall call);
}
