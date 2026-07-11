package com.github.khopland.ssequerybridge.mvc;

import com.github.khopland.ssequerybridge.QueryKey;
import com.github.khopland.ssequerybridge.UpdateEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class InMemoryUpdateBrokerTest {
    @Test void fansOutGloballyAndByExactTopic() {
        var broker = new InMemoryUpdateBroker();
        var global = new ArrayList<UpdateEvent>();
        var orders = new ArrayList<UpdateEvent>();
        broker.subscribe(Set.of(), global::add);
        broker.subscribe(Set.of("orders"), orders::add);
        broker.publish(event("orders"));
        broker.publish(event("order"));
        assertThat(global).hasSize(2);
        assertThat(orders).extracting(UpdateEvent::topic).containsExactly("orders");
    }

    @Test void closingSubscriptionStopsDelivery() {
        var broker = new InMemoryUpdateBroker();
        var received = new ArrayList<UpdateEvent>();
        var subscription = broker.subscribe(Set.of(), received::add);
        subscription.close();
        broker.publish(event("orders"));
        assertThat(received).isEmpty();
        assertThat(broker.subscriberCount()).isZero();
    }

    private static UpdateEvent event(String topic) {
        return new UpdateEvent("id-" + topic, topic, List.of(QueryKey.of(topic)), Instant.EPOCH);
    }
}
