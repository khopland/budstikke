package io.github.khopland.ssequerybridge;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Process-local best-effort delivery to exact-topic subscriptions.
 *
 * <p>Publishing is synchronous on the calling thread. Concurrent publishers may invoke the same
 * subscriber concurrently, and registration order is not part of the interface. A subscriber
 * {@link RuntimeException} closes only that subscription, notifies the failure observer once, and
 * does not interrupt other subscribers. {@link Error} values propagate.
 *
 * <p>Closing the fan-out deactivates every subscription. Later publish and subscribe calls fail.
 */
public final class ExactTopicFanout implements InvalidationPublisher, InvalidationSubscriber, AutoCloseable {
    private final CopyOnWriteArrayList<FanoutSubscription> subscriptions = new CopyOnWriteArrayList<>();
    private final Consumer<Throwable> failureObserver;
    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * Creates a fan-out with a required subscriber-failure observer. Runtime exceptions thrown by
     * the observer are ignored so diagnostics cannot interrupt delivery.
     */
    public ExactTopicFanout(Consumer<Throwable> failureObserver) {
        this.failureObserver = Objects.requireNonNull(failureObserver, "failureObserver");
    }

    @Override
    public void publish(InvalidationEvent event) {
        Objects.requireNonNull(event, "event");
        ensureOpen();
        for (var subscription : subscriptions) subscription.deliver(event);
    }

    @Override
    public Subscription subscribe(Set<String> exactTopics, Consumer<InvalidationEvent> consumer) {
        Objects.requireNonNull(exactTopics, "exactTopics");
        Objects.requireNonNull(consumer, "consumer");
        ensureOpen();
        if (exactTopics.isEmpty()) throw new IllegalArgumentException("exactTopics must not be empty");
        if (exactTopics.stream().anyMatch(topic -> !InvalidationEvent.isValidTopic(topic)))
            throw new IllegalArgumentException("exactTopics contains an invalid topic");

        var subscription = new FanoutSubscription(Set.copyOf(exactTopics), consumer);
        subscriptions.add(subscription);
        if (closed.get()) {
            subscription.close();
            throw new IllegalStateException("Exact-topic fan-out is closed");
        }
        return subscription;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        subscriptions.forEach(FanoutSubscription::close);
        subscriptions.clear();
    }

    private void report(Throwable failure) {
        try {
            failureObserver.accept(failure);
        } catch (RuntimeException ignored) {
            // Diagnostics must not interrupt unrelated subscribers.
        }
    }

    private void ensureOpen() {
        if (closed.get()) throw new IllegalStateException("Exact-topic fan-out is closed");
    }

    private final class FanoutSubscription implements Subscription {
        private final Set<String> topics;
        private final Consumer<InvalidationEvent> consumer;
        private final AtomicBoolean active = new AtomicBoolean(true);
        private final AtomicBoolean failureReported = new AtomicBoolean();

        private FanoutSubscription(Set<String> topics, Consumer<InvalidationEvent> consumer) {
            this.topics = topics;
            this.consumer = consumer;
        }

        private void deliver(InvalidationEvent event) {
            if (!active.get() || !topics.contains(event.topic())) return;
            try {
                consumer.accept(event);
            } catch (RuntimeException failure) {
                close();
                if (failureReported.compareAndSet(false, true)) report(failure);
            }
        }

        @Override
        public void close() {
            if (active.compareAndSet(true, false)) subscriptions.remove(this);
        }
    }
}
