package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** A hall call, tracked from button press to pickup so it can be reassigned and measured. */
final class HallCall {
    private static final AtomicLong SEQ = new AtomicLong();

    final long id = SEQ.incrementAndGet();
    final int floor;
    final Direction direction;
    final long createdTick;

    // Mutable lifecycle state: written ONLY by ElevatorSystem on the dispatcher thread
    // (via the package-private mark* methods); volatile so callers can read it safely.
    private volatile CallStatus status = CallStatus.PENDING;
    private volatile int elevatorId = -1;
    private volatile long servedTick = -1;

    HallCall(int floor, Direction direction, long createdTick) {
        this.floor = floor;
        this.direction = direction;
        this.createdTick = createdTick;
    }

    public CallStatus status() { return status; }
    public int elevatorId() { return elevatorId; }
    public long waitTicks() { return servedTick - createdTick; }

    // Precondition for all mark* methods: call them ONLY from ElevatorSystem on the
    // dispatcher thread. Package-private visibility limits who CAN call them; it does not
    // enforce thread confinement. Two separate writes (elevatorId, then status) are only
    // safe because there is a single writer; readers may briefly see one without the other.
    void markAssigned(int id) { elevatorId = id; status = CallStatus.ASSIGNED; }
    void markPending() { elevatorId = -1; status = CallStatus.PENDING; }
    void markServed(long tick) { servedTick = tick; status = CallStatus.SERVED; }

    @Override public String toString() {
        return "Call#" + id + "[" + floor + " " + direction + ", " + status
                + (elevatorId > 0 ? ", E" + elevatorId : "") + "]";
    }
}
