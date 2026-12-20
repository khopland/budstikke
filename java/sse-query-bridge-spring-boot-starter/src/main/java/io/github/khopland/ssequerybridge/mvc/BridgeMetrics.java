package io.github.khopland.ssequerybridge.mvc;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;

/** Optional, tag-free Micrometer instruments. */
final class BridgeMetrics {
    static final BridgeMetrics NONE = new BridgeMetrics(null);
    private final MeterRegistry registry;
    private final AtomicInteger active = new AtomicInteger();

    BridgeMetrics(MeterRegistry registry) {
        this.registry = registry;
        if (registry != null) registry.gauge("sse.query.bridge.streams.active", active);
    }

    void opened() { active.incrementAndGet(); increment("sse.query.bridge.streams.opened"); }
    void closed() { active.decrementAndGet(); increment("sse.query.bridge.streams.closed"); }
    void published() { increment("sse.query.bridge.invalidations.published"); }
    void publishFailed() { increment("sse.query.bridge.invalidations.publish.failures"); }
    void delivered() { increment("sse.query.bridge.invalidations.delivered"); }
    void dropped() { increment("sse.query.bridge.streams.dropped"); }
    void tokensRejected(int count) { if (registry != null) registry.counter("sse.query.bridge.tokens.rejected").increment(count); }
    private void increment(String name) { if (registry != null) registry.counter(name).increment(); }
}
