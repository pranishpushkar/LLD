package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** What happened when a car stopped at a floor. */
record Arrival(int elevatorId, int floor, Direction servedDirection, List<HallCall> servedCalls) { }
