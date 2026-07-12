package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class InMemoryUpdateBrokerTest {
    @Test void fansOutByExactTopic() {
        var broker = new InMemoryUpdateBroker();
        var orders = new ArrayList<InvalidationEvent>();
        broker.subscribe(Set.of("orders"), orders::add);
        broker.publish(event("orders"));
        broker.publish(event("order"));
        assertThat(orders).extracting(InvalidationEvent::topic).containsExactly("orders");
    }

    @Test void closingSubscriptionStopsDelivery() {
        var broker = new InMemoryUpdateBroker();
        var received = new ArrayList<InvalidationEvent>();
        var subscription = broker.subscribe(Set.of("orders"), received::add);
        subscription.close();
        broker.publish(event("orders"));
        assertThat(received).isEmpty();
        assertThat(broker.subscriberCount()).isZero();
    }

    private static InvalidationEvent event(String topic) {
        return new InvalidationEvent(1, "id-" + topic, topic, Instant.EPOCH);
    }
}
