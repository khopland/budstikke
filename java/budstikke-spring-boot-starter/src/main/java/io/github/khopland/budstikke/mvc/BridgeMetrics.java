package io.github.khopland.budstikke.mvc;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;

/** Optional, tag-free Micrometer instruments. */
final class BridgeMetrics {
    static final BridgeMetrics NONE = new BridgeMetrics(null);
    private final MeterRegistry registry;
    private final AtomicInteger active = new AtomicInteger();

    BridgeMetrics(MeterRegistry registry) {
        this.registry = registry;
        if (registry != null) registry.gauge("budstikke.streams.active", active);
    }

    void opened() { active.incrementAndGet(); increment("budstikke.streams.opened"); }
    void closed() { active.decrementAndGet(); increment("budstikke.streams.closed"); }
    void published() { increment("budstikke.invalidations.published"); }
    void publishFailed() { increment("budstikke.invalidations.publish.failures"); }
    void delivered() { increment("budstikke.invalidations.delivered"); }
    void dropped() { increment("budstikke.streams.dropped"); }
    void tokensRejected(int count) { if (registry != null) registry.counter("budstikke.tokens.rejected").increment(count); }
    private void increment(String name) { if (registry != null) registry.counter(name).increment(); }
}
