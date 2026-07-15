package io.github.khopland.ssequerybridge.redis;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;

final class RedisBridgeMetrics {
    static final RedisBridgeMetrics NONE = new RedisBridgeMetrics(null);
    private final MeterRegistry registry;
    private final AtomicInteger state = new AtomicInteger();
    RedisBridgeMetrics(MeterRegistry registry) {
        this.registry = registry;
        if (registry != null) registry.gauge("sse.query.bridge.redis.state", state);
    }
    void state(RedisPubSubTransport.State value) { state.set(value.ordinal()); }
    void published() { increment("sse.query.bridge.redis.events.published"); }
    void delivered() { increment("sse.query.bridge.redis.events.delivered"); }
    void failure() { increment("sse.query.bridge.redis.failures"); }
    void subscriberFailed() { increment("sse.query.bridge.subscriber.failures"); }
    private void increment(String name) { if (registry != null) registry.counter(name).increment(); }
}
