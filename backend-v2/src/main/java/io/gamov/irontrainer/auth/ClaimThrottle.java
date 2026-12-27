package io.gamov.irontrainer.auth;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Counts failed attempts per connecting client and forgets them after the window
 * (ADR 0080). Used by device pairing and the admin login. In-process, because the
 * app runs as a single instance. Every call costs amortized constant time. */
@ApplicationScoped
public class ClaimThrottle {

    static final long WINDOW_NANOS = TimeUnit.SECONDS.toNanos(60);
    static final int MAX_FAILURES = 10;
    /** Applies to each of the two maps below, so at most twice this many clients are held. */
    static final int MAX_CLIENTS = 5_000;

    private final LongSupplier nanoClock;

    // Both are ordered by latest failure, so expired entries are always at the front.
    // Clients at the limit are kept apart so that newly seen clients cannot displace them.
    private final Map<String, Deque<Long>> belowLimit = new LinkedHashMap<>();
    private final Map<String, Deque<Long>> atLimit = new LinkedHashMap<>();

    public ClaimThrottle() {
        this(System::nanoTime);
    }

    ClaimThrottle(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    public synchronized boolean throttled(String client) {
        long now = nanoClock.getAsLong();
        dropExpiredClients(now);
        Deque<Long> failures = atLimit.get(client);
        if (failures == null) {
            return false;
        }
        dropExpiredFailures(failures, now);
        return failures.size() >= MAX_FAILURES;
    }

    public synchronized void recordFailure(String client) {
        long now = nanoClock.getAsLong();
        dropExpiredClients(now);
        Deque<Long> failures = belowLimit.remove(client);
        if (failures == null) {
            failures = atLimit.remove(client);
        }
        if (failures == null) {
            failures = new ArrayDeque<>();
        }
        dropExpiredFailures(failures, now);
        failures.addLast(now);
        if (failures.size() > MAX_FAILURES) {
            failures.pollFirst();
        }
        Map<String, Deque<Long>> target = failures.size() >= MAX_FAILURES ? atLimit : belowLimit;
        if (target.size() >= MAX_CLIENTS) {
            removeFirst(target);
        }
        target.put(client, failures);
    }

    public synchronized void clear(String client) {
        belowLimit.remove(client);
        atLimit.remove(client);
    }

    synchronized int trackedClients() {
        return belowLimit.size() + atLimit.size();
    }

    private void dropExpiredClients(long now) {
        dropExpiredClients(belowLimit, now);
        dropExpiredClients(atLimit, now);
    }

    private static void dropExpiredClients(Map<String, Deque<Long>> clients, long now) {
        Iterator<Deque<Long>> it = clients.values().iterator();
        while (it.hasNext() && expired(it.next().peekLast(), now)) {
            it.remove();
        }
    }

    private static void dropExpiredFailures(Deque<Long> failures, long now) {
        while (!failures.isEmpty() && expired(failures.peekFirst(), now)) {
            failures.pollFirst();
        }
    }

    private static boolean expired(long failedAt, long now) {
        return now - failedAt > WINDOW_NANOS;
    }

    private static void removeFirst(Map<String, Deque<Long>> clients) {
        Iterator<String> it = clients.keySet().iterator();
        it.next();
        it.remove();
    }
}
