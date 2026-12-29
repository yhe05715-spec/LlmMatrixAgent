package io.llmmatrix.agent.portal;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;

import io.llmmatrix.agent.api.SupportChat.Agent;

public final class RequestLimits {

    private static final long WINDOW_MILLIS = 60_000;
    private static final int MAX_TRACKED_KEYS = 4_096;
    private final Clock clock;
    private final int visitorLimit;
    private final int addressLimit;
    private final Map<Key, ArrayDeque<Long>> visitors = new HashMap<>();
    private final Map<Key, ArrayDeque<Long>> addresses = new HashMap<>();
    private final Semaphore inFlight = new Semaphore(4);
    private long lastCleanup;

    public RequestLimits(Clock clock) {
        this(clock,10,30);
    }

    public RequestLimits(Clock clock,int visitorLimit,int addressLimit) {
        this.clock = clock;
        this.visitorLimit=visitorLimit;
        this.addressLimit=addressLimit;
    }

    public synchronized Integer acquire(Agent agent, String visitor, String address) {
        long now = clock.millis();
        if (now - lastCleanup >= WINDOW_MILLIS || visitors.size() >= MAX_TRACKED_KEYS
                || addresses.size() >= MAX_TRACKED_KEYS) {
            cleanup(visitors, now);
            cleanup(addresses, now);
            lastCleanup = now;
        }
        Key visitorKey = new Key(agent, visitor);
        Key addressKey = new Key(agent, address);
        int wait = Math.max(retryAfter(addresses, addressKey, addressLimit, now), retryAfter(visitors, visitorKey, visitorLimit, now));
        if (wait > 0) {
            return wait;
        }
        if (!inFlight.tryAcquire()) {
            return 1;
        }
        addresses.computeIfAbsent(addressKey, ignored -> new ArrayDeque<>()).addLast(now);
        visitors.computeIfAbsent(visitorKey, ignored -> new ArrayDeque<>()).addLast(now);
        return null;
    }

    public void release() {
        inFlight.release();
    }

    private int retryAfter(Map<Key, ArrayDeque<Long>> buckets, Key key, int limit, long now) {
        var bucket = buckets.get(key);
        if (bucket == null) {
            return buckets.size() < MAX_TRACKED_KEYS ? 0 : 60;
        }
        expire(bucket, now);
        return bucket.size() < limit ? 0 : Math.max(1, (int) ((bucket.getFirst() + WINDOW_MILLIS - now + 999) / 1000));
    }

    private void cleanup(Map<Key, ArrayDeque<Long>> buckets, long now) {
        buckets.values().removeIf(bucket -> {
            expire(bucket, now);
            return bucket.isEmpty();
        });
    }

    private void expire(ArrayDeque<Long> bucket, long now) {
        while (!bucket.isEmpty() && bucket.getFirst() <= now - WINDOW_MILLIS) {
            bucket.removeFirst();
        }
    }

    private record Key(Agent agent, String value) {
    }
}
