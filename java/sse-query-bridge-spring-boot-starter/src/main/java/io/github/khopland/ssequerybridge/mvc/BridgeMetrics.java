package io.github.khopland.ssequerybridge.mvc;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Optional, tag-free Micrometer instruments for the MVC bridge. */
final class BridgeMetrics {
    private static final Logger LOG = LoggerFactory.getLogger(BridgeMetrics.class);
    private static final AtomicLong NEXT_SUBSCRIBER_WARNING = new AtomicLong();
    static final BridgeMetrics NONE = new BridgeMetrics(null);
    private final MeterRegistry registry;
    private final AtomicInteger active = new AtomicInteger();

    BridgeMetrics(MeterRegistry registry) {
        this.registry = registry;
        if (registry != null) registry.gauge("sse.query.bridge.connections.active", active);
    }

    void opened() { active.incrementAndGet(); increment("sse.query.bridge.connections.opened"); }
    void closed() { active.decrementAndGet(); increment("sse.query.bridge.connections.closed"); }
    void published() { increment("sse.query.bridge.events.published"); }
    void delivered() { increment("sse.query.bridge.events.delivered"); }
    void dropped() { increment("sse.query.bridge.events.dropped"); }
    void ready() { increment("sse.query.bridge.events.ready"); }
    void resync() { increment("sse.query.bridge.events.resync"); }
    void authorizationDenied() { increment("sse.query.bridge.authorization.denied"); }
    void subscriberFailed(Throwable failure) {
        increment("sse.query.bridge.subscriber.failures");
        long now = System.nanoTime(), next = NEXT_SUBSCRIBER_WARNING.get();
        if (now >= next && NEXT_SUBSCRIBER_WARNING.compareAndSet(next, now + TimeUnit.MINUTES.toNanos(1)))
            LOG.warn("Closing invalidation subscriber after callback failure: {}", failure.getMessage());
    }
    private void increment(String name) { if (registry != null) registry.counter(name).increment(); }
}
