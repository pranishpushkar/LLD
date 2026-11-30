package elevator;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

enum CallStatus { PENDING, ASSIGNED, SERVED }
