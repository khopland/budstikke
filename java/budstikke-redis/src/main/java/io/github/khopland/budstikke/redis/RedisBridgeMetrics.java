package io.github.khopland.budstikke.redis;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;

final class RedisBridgeMetrics {
    static final RedisBridgeMetrics NONE = new RedisBridgeMetrics(null);
    private final MeterRegistry registry;
    private final AtomicInteger state = new AtomicInteger();
    RedisBridgeMetrics(MeterRegistry registry) {
        this.registry = registry;
        if (registry != null) registry.gauge("budstikke.redis.state", state);
    }
    void state(RedisLiveBus.State value) { state.set(value.ordinal()); }
    void published() { increment("budstikke.redis.events.published"); }
    void delivered() { increment("budstikke.redis.events.delivered"); }
    void gap() { increment("budstikke.redis.gaps"); }
    void failure() { increment("budstikke.redis.failures"); }
    private void increment(String name) { if (registry != null) registry.counter(name).increment(); }
}
