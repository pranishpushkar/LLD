package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Wait-time metrics: the numbers the design is optimised for. */
final class WaitTimeMetrics implements SystemListener {
    private final List<Long> waits = Collections.synchronizedList(new ArrayList<>());

    @Override public void onCallServed(HallCall c) { waits.add(c.waitTicks()); }

    int count() { return waits.size(); }

    long percentile(double p) {
        List<Long> sorted;
        synchronized (waits) { sorted = new ArrayList<>(waits); }
        if (sorted.isEmpty()) return 0;
        Collections.sort(sorted);
        int idx = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, idx));
    }

    long max() { return percentile(100); }
}
