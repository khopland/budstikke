package io.github.khopland.budstikke.postgres;

import io.micrometer.core.instrument.MeterRegistry;

final class PostgresBridgeMetrics {
    static final PostgresBridgeMetrics NONE = new PostgresBridgeMetrics(null);
    private final MeterRegistry registry;
    PostgresBridgeMetrics(MeterRegistry registry) { this.registry = registry; }
    void state(PostgresLiveBus bus) {
        if (registry != null) registry.gauge("budstikke.postgres.state", bus, value -> value.state().ordinal());
    }
    void published() { increment("budstikke.postgres.events.published"); }
    void delivered() { increment("budstikke.postgres.events.delivered"); }
    void gap() { increment("budstikke.postgres.gaps"); }
    void failure() { increment("budstikke.postgres.failures"); }
    private void increment(String name) { if (registry != null) registry.counter(name).increment(); }
}
