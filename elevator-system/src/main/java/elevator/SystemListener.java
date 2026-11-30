package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

interface SystemListener {
    default void onCallAssigned(HallCall call, int elevatorId) { }
    default void onCallServed(HallCall call) { }
    default void onArrived(Arrival arrival) { }
    default void onModeChanged(int elevatorId, ElevatorMode mode) { }
}
