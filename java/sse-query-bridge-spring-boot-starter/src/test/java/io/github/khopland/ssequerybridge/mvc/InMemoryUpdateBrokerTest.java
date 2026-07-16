package io.github.khopland.ssequerybridge.mvc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InMemoryUpdateBrokerTest {
    @Test
    void publishedEventsStillReachLegacyBrokerSubscriptions() {
        var broker = new InMemoryUpdateBroker();
        var received = new AtomicReference<InvalidationEvent>();
        var subscription = broker.subscribe(Set.of("todos"), received::set);
        var event = new InvalidationEvent(1, "event-1", "todos", Instant.parse("2026-01-01T00:00:00Z"));

        broker.publish(event);

        assertThat(received.get()).isSameAs(event);
        subscription.close();
    }
}
