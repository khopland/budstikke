package io.github.khopland.ssequerybridge.mvc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.Subscription;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Bounded checks for the process-local fan-out used by the MVC starter. */
class OperatingEnvelopeTest {
    private static final int CONNECTIONS = 1_000;
    private static final int EVENTS = 100;

    @Test
    void churnAndFanoutReleaseEverySubscription() {
        var broker = new InMemoryUpdateBroker();
        var deliveries = new AtomicInteger();
        java.util.List<Subscription> subscriptions = java.util.stream.IntStream.range(0, CONNECTIONS)
            .mapToObj(ignored -> broker.subscribe(Set.of("orders"), event -> deliveries.incrementAndGet()))
            .toList();

        for (int event = 0; event < EVENTS; event++)
            broker.publish(new InvalidationEvent(1, "event-" + event, "orders", Instant.EPOCH));

        assertThat(deliveries).hasValue(CONNECTIONS * EVENTS);
        subscriptions.forEach(Subscription::close);
        assertThat(broker.subscriberCount()).isZero();
    }

    @Test
    void aSlowConsumerCannotAccumulateUnboundedBrokerState() {
        var broker = new InMemoryUpdateBroker();
        var subscription = broker.subscribe(Set.of("orders"), ignored -> { });

        for (int event = 0; event < 10_000; event++)
            broker.publish(new InvalidationEvent(1, "event-" + event, "orders", Instant.EPOCH));

        assertThat(broker.subscriberCount()).isOne();
        subscription.close();
        assertThat(broker.subscriberCount()).isZero();
    }
}
