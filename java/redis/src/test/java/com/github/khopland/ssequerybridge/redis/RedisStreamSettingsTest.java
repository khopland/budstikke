package com.github.khopland.ssequerybridge.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RedisStreamSettingsTest {

    @Test
    void exposesSafeDefaults() {
        RedisStreamSettings settings = RedisStreamSettings.defaults();

        assertEquals("sse-query-bridge:updates", settings.key());
        assertEquals(10_000, settings.maxLength());
        assertEquals(Duration.ofSeconds(2), settings.pollTimeout());
        assertEquals(100, settings.batchSize());
    }

    @Test
    void rejectsValuesThatCouldCreateAnUnboundedOrBusyLog() {
        assertThrows(IllegalArgumentException.class,
                () -> new RedisStreamSettings(" ", 1, Duration.ofSeconds(1), 1));
        assertThrows(IllegalArgumentException.class,
                () -> new RedisStreamSettings("updates", 0, Duration.ofSeconds(1), 1));
        assertThrows(IllegalArgumentException.class,
                () -> new RedisStreamSettings("updates", 1, Duration.ZERO, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new RedisStreamSettings("updates", 1, Duration.ofSeconds(1), 0));
    }
}
