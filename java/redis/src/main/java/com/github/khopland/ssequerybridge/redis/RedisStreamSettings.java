package com.github.khopland.ssequerybridge.redis;

import java.time.Duration;
import java.util.Objects;

/** Configuration for the Redis Stream backing the live-update log. */
public record RedisStreamSettings(String key, long maxLength, Duration pollTimeout, int batchSize) {

    public static final String DEFAULT_KEY = "sse-query-bridge:updates";

    public RedisStreamSettings {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key must not be blank");
        }
        if (maxLength < 1) {
            throw new IllegalArgumentException("maxLength must be positive");
        }
        Objects.requireNonNull(pollTimeout, "pollTimeout");
        if (pollTimeout.isNegative() || pollTimeout.isZero()) {
            throw new IllegalArgumentException("pollTimeout must be positive");
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
    }

    public static RedisStreamSettings defaults() {
        return new RedisStreamSettings(DEFAULT_KEY, 10_000, Duration.ofSeconds(2), 100);
    }
}
