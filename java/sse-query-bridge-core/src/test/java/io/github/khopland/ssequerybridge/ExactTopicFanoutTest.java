package io.github.khopland.ssequerybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ExactTopicFanoutTest {
    @Test
    void deliversOnlyToMatchingExactTopicsAndStopsAfterClose() {
        var received = new ArrayList<String>();
        try (var fanout = new ExactTopicFanout(failure -> {})) {
            var subscription = fanout.subscribe(Set.of("orders"), event -> received.add(event.topic()));
            fanout.publish(event("orders"));
            fanout.publish(event("order"));
            subscription.close();
            fanout.publish(event("orders"));
        }
        assertThat(received).containsExactly("orders");
    }

    @Test
    void rejectsEmptyAndInvalidTopicSets() {
        try (var fanout = new ExactTopicFanout(failure -> {})) {
            assertThatIllegalArgumentException().isThrownBy(() -> fanout.subscribe(Set.of(), event -> {}));
            assertThatIllegalArgumentException().isThrownBy(() -> fanout.subscribe(Set.of("not valid"), event -> {}));
        }
    }

    @Test
    void closesFailingSubscriberReportsOnceAndContinuesFanout() {
        var failures = new ArrayList<Throwable>();
        var delivered = new AtomicInteger();
        try (var fanout = new ExactTopicFanout(failures::add)) {
            fanout.subscribe(Set.of("orders"), event -> { throw new IllegalStateException("broken subscriber"); });
            fanout.subscribe(Set.of("orders"), event -> delivered.incrementAndGet());
            fanout.publish(event("orders"));
            fanout.publish(event("orders"));
        }
        assertThat(failures).singleElement().extracting(Throwable::getMessage).isEqualTo("broken subscriber");
        assertThat(delivered).hasValue(2);
    }

    @Test
    void observerFailureDoesNotInterruptOtherSubscribers() {
        var delivered = new AtomicInteger();
        try (var fanout = new ExactTopicFanout(failure -> { throw new IllegalStateException("observer failed"); })) {
            fanout.subscribe(Set.of("orders"), event -> { throw new IllegalStateException("subscriber failed"); });
            fanout.subscribe(Set.of("orders"), event -> delivered.incrementAndGet());
            fanout.publish(event("orders"));
        }
        assertThat(delivered).hasValue(1);
    }

    @Test
    void supportsSelfCloseAndReentrantPublish() {
        var self = new AtomicReference<Subscription>();
        var selfDeliveries = new AtomicInteger();
        var nestedDeliveries = new AtomicInteger();
        try (var fanout = new ExactTopicFanout(failure -> {})) {
            self.set(fanout.subscribe(Set.of("orders"), event -> {
                selfDeliveries.incrementAndGet();
                self.get().close();
                fanout.publish(event("customers"));
            }));
            fanout.subscribe(Set.of("customers"), event -> nestedDeliveries.incrementAndGet());
            fanout.publish(event("orders"));
            fanout.publish(event("orders"));
        }
        assertThat(selfDeliveries).hasValue(1);
        assertThat(nestedDeliveries).hasValue(1);
    }

    @Test
    void closingFanoutDeactivatesSubscriptionsAndRejectsLaterCalls() {
        var delivered = new AtomicInteger();
        var fanout = new ExactTopicFanout(failure -> {});
        fanout.subscribe(Set.of("orders"), event -> delivered.incrementAndGet());
        fanout.close();

        assertThatIllegalStateException().isThrownBy(() -> fanout.publish(event("orders")));
        assertThatIllegalStateException().isThrownBy(() -> fanout.subscribe(Set.of("orders"), event -> {}));
        assertThat(delivered).hasValue(0);
    }

    @Test
    void handlesBoundedSubscriptionChurn() {
        var deliveries = new AtomicInteger();
        try (var fanout = new ExactTopicFanout(failure -> {})) {
            var subscriptions = java.util.stream.IntStream.range(0, 1_000)
                .mapToObj(ignored -> fanout.subscribe(Set.of("orders"), event -> deliveries.incrementAndGet()))
                .toList();
            for (int index = 0; index < 100; index++) fanout.publish(event("orders"));
            subscriptions.forEach(Subscription::close);
            fanout.publish(event("orders"));
        }
        assertThat(deliveries).hasValue(100_000);
    }

    private static InvalidationEvent event(String topic) {
        return new InvalidationEvent(1, "id-" + topic, topic, Instant.EPOCH);
    }
}
