# Elevator System (LLD)

Low-level design of a multi-elevator control system in Java, written to the bar of a staff (L6) interview: ETA-based dispatch, a single-threaded dispatcher, failure handling, reassignment, metrics and deterministic tests.

![Class diagram](docs/class-diagram.png)

## Problem statement

Design the software that controls a bank of elevators in a building. Passengers on any floor press UP or DOWN to call an elevator; inside a car they press a destination floor. The system decides which car answers each call and the order in which each car serves its stops.

### Functional requirements
1. N elevators serving floors `min..max` (both configurable).
2. **Hall calls:** UP or DOWN from a floor (no DOWN at the bottom floor, no UP at the top).
3. **Car calls:** a destination floor pressed inside a car.
4. **Dispatch:** each hall call is assigned to one elevator, using a pluggable policy.
5. **Scheduling:** each car serves its stops efficiently and never picks up a caller going the other way.
6. **Maintenance:** any car can be taken out of service and brought back; no call is ever lost.
7. **Status:** every call is tracked from button press to pickup.
8. Invalid input (bad floor, elevator or direction) is rejected.

### Non-functional requirements
- Optimise for passenger wait time (p50 and p95, plus max), not distance travelled.
- Thread-safe under concurrent button presses, with no races or double assignment.
- No starvation: every call is served within a bounded time.
- Deterministic and testable without sleeps or real timers.
- New policies, displays and metrics can be added without changing core classes.

### Assumptions
Time moves in ticks: a car moves one floor per tick, and its doors stay open for a fixed number of ticks at each stop. All cars serve all floors, and one controller runs the bank.

### Out of scope
Weight and capacity limits, emergency modes, door sensors, the hardware layer, energy use and floor access control.

## Entities

| # | Entity | Kind | Responsibility | Key fields / values | Relationships |
|---|---|---|---|---|---|
| 1 | `ElevatorSystem` | Class | Single entry point: takes in requests, dispatches, handles failures, rebalances, runs the tick loop | `inbox`, `openCalls`, `policy`, `listeners`, `allowReassignment` | Owns 1..N `Elevator`; tracks `HallCall`s; uses `DispatchPolicy`; notifies `SystemListener`s |
| 2 | `Elevator` | Class | One car: moves, stops, keeps doors open, serves its calls, estimates its ETA | `id`, `mode`, `dwell`, `carCalls`, `upCalls`, `downCalls` | Owns 1 `Route`; serves `HallCall`s; creates `Arrival`s |
| 3 | `Route` | Class (can be copied) | LOOK scheduling state | `floor`, `dir`, `up`, `down` | Owned by `Elevator`; copied to estimate ETAs |
| 4 | `HallCall` | Class (tracked from start to finish) | A hall call from press to pickup | `id`, `floor`, `direction`, `createdTick`, `status`, `elevatorId` | Tracked by `ElevatorSystem`; served by `Elevator` |
| 5 | Car call | `int` floor | A destination pressed inside a car | floor | Stored in `Elevator.carCalls` |
| 6 | `Arrival` | Record | Event: a car stopped and served some calls | `elevatorId`, `floor`, `servedDirection`, `servedCalls` | Created by `Elevator`; sent to listeners |
| 7 | `DispatchPolicy` | Interface (Strategy) | Chooses the elevator for a hall call | `choose(elevators, call)` | Used by `ElevatorSystem` |
| 8 | `EtaDispatchPolicy` | Class | Default policy: lowest ETA, ties broken by load, then id | — | Implements `DispatchPolicy` |
| 9 | `SystemListener` | Interface (Observer) | Receives system events | `onCallAssigned`, `onCallServed`, `onArrived`, `onModeChanged` | Notified by `ElevatorSystem` |
| 10 | `WaitTimeMetrics` | Class | Wait-time p50, p95 and max | waits | Implements `SystemListener` |
| 11 | `Direction` | Enum | Car or caller direction | UP, DOWN, IDLE | Used by `Route`, `HallCall`, `Arrival` |
| 12 | `ElevatorMode` | Enum | Whether a car can take calls | IN_SERVICE, MAINTENANCE | Used by `Elevator` |
| 13 | `CallStatus` | Enum | Hall call lifecycle | PENDING, ASSIGNED, SERVED | Used by `HallCall` |

Deliberately not classes: Floor and Building (an `int` range), Buttons (the API methods), Door (the `dwell` timer), Display (a `SystemListener`), Passenger (not modelled).

## Key design decisions

- **ETA-based dispatch.** `Elevator.etaTicks()` copies the car's `Route`, adds the candidate stop, and simulates the trip, counting floors travelled plus door time at each earlier stop. Cost is O(stops) per car.
- **LOOK scheduling with two sorted sets.** `up` holds stops served while going up; `down` holds stops served while going down. Next stop is `ceiling` or `floor` of the current floor; the car reverses when nothing is left ahead.
- **One thread owns all state.** Public methods only enqueue commands; one dispatcher thread applies them in `tick()`. Elevators need no locks, every decision sees one consistent view, and tests drive `tick()` directly.
- **No lost calls.** Taking a car out of service hands its hall calls back for re-dispatch right away. If every car is down, calls stay `PENDING` and are retried each tick.
- **Reassignment.** Every 5 ticks, an assigned call moves to another car if that car's ETA is at least 4 ticks better. The margin stops calls bouncing between cars. It can be switched off, for example once a destination-dispatch screen has told the passenger which car is coming.
- **Controlled mutation.** Only `ElevatorSystem` changes a `HallCall`'s state, through package-private `mark*` methods, and only on the dispatcher thread.

## Project layout

```
elevator-system/
├── src/main/java/elevator/   # one class per file
├── src/test/java/elevator/   # ElevatorSystemTest (dependency-free runner)
├── docs/class-diagram.png
└── run.sh                    # compile, run tests, run demo
```

## Build and run

Requires JDK 17+ (uses records and `Stream.toList()`).

```bash
./run.sh
```

Or by hand:

```bash
mkdir -p out
javac -d out $(find src -name '*.java')
java -cp out elevator.ElevatorSystemTest   # 9 tests
java -cp out elevator.ElevatorSystem       # morning-rush demo with a car failing mid-run
```

## Tests

| Test | What it checks |
|---|---|
| Direction-aware skip | A DOWN caller is passed on the way up and picked up on the way down |
| Same-floor call | Served on the same tick, wait 0 |
| Back-to-back calls | Two quick calls go to different idle cars |
| Car call | A destination pressed inside the car is served |
| Maintenance failover | A failed car's calls are served by another car |
| All cars down | Call stays `PENDING`, then is served when a car returns |
| Rebalance | A call moves when its car gets slower, and the old car no longer stops there |
| Invalid input | Bad floors, directions and elevator ids are rejected |
| Load test | 1,200+ random calls with a failure mid-run: all served, max wait bounded |

## Possible extensions

- Capacity and load: filter full cars in `DispatchPolicy.choose()` before comparing ETAs.
- Destination dispatch: group riders by destination in the lobby.
- Zoning and express cars for tall buildings, with one controller per zone.
- Event-driven rebalancing (dirty flags) plus an age-based trigger for fairness.
- Controller failover: a standby controller rebuilds its state from the cars.
