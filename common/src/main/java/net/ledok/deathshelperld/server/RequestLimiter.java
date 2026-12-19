package net.ledok.deathshelperld.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Per-player limits for client requests (audit L2): a token bucket for requests, and one log line per player and
 * minute for refused ones. Used on the server thread only.
 */
final class RequestLimiter {

    /** Requests a player may send at once: opening entries one after another in the death log screen stays well below. */
    static final int BURST = 10;
    /** Requests a player gets back per second. */
    static final int PER_SECOND = 4;
    static final long LOG_INTERVAL_NANOS = 60_000_000_000L;

    private static final long NANOS_PER_TOKEN = 1_000_000_000L / PER_SECOND;

    private final LongSupplier clock;
    private final Map<UUID, Bucket> buckets = new HashMap<>();
    private final Map<UUID, Long> lastLogged = new HashMap<>();

    private static final class Bucket {
        double tokens = BURST;
        long updated;
    }

    RequestLimiter(LongSupplier nanoClock) {
        this.clock = nanoClock;
    }

    RequestLimiter() {
        this(System::nanoTime);
    }

    /** Takes one request from the player's allowance: false if they have none left. */
    boolean tryAcquire(UUID player) {
        long now = clock.getAsLong();
        var bucket = buckets.computeIfAbsent(player, id -> {
            var fresh = new Bucket();
            fresh.updated = now;
            return fresh;
        });
        bucket.tokens = Math.min(BURST, bucket.tokens + (double) (now - bucket.updated) / NANOS_PER_TOKEN);
        bucket.updated = now;
        if (bucket.tokens < 1) return false;
        bucket.tokens -= 1;
        return true;
    }

    /** Whether a refused request of this player should be logged: at most once a minute. */
    boolean shouldLog(UUID player) {
        long now = clock.getAsLong();
        var last = lastLogged.get(player);
        if (last != null && now - last < LOG_INTERVAL_NANOS) return false;
        lastLogged.put(player, now);
        return true;
    }

    void clear() {
        buckets.clear();
        lastLogged.clear();
    }
}
