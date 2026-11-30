package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

enum Direction {
    UP, DOWN, IDLE;

    Direction opposite() {
        return this == UP ? DOWN : this == DOWN ? UP : IDLE;
    }
}
