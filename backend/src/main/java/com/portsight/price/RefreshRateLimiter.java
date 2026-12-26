package com.portsight.price;

import com.portsight.exception.RateLimitExceededException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-user sliding-window rate limiter for manual price refresh requests.
 */
@Component
public class RefreshRateLimiter {

    private final Clock clock;
    private final int maxRequestsPerMinute;
    private final Map<String, Deque<Instant>> requestTimestamps = new ConcurrentHashMap<>();

    @Autowired
    public RefreshRateLimiter(
            Clock clock,
            @Value("${app.price-sync.refresh-max-per-minute:10}") int maxRequestsPerMinute) {
        this.clock = clock;
        this.maxRequestsPerMinute = maxRequestsPerMinute;
    }

    public void checkAndConsume(String userKey) {
        Instant now = clock.instant();
        Instant cutoff = now.minusSeconds(60);

        Deque<Instant> timestamps = requestTimestamps.computeIfAbsent(userKey, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerMinute) {
                throw new RateLimitExceededException(
                        "Price refresh rate limit exceeded (" + maxRequestsPerMinute + " per minute). Please wait briefly."
                );
            }
            timestamps.addLast(now);
        }
    }

    public void reset() {
        requestTimestamps.clear();
    }
}
