package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.ExactTopicFanout;
import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.Subscription;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Compatibility wrapper for the process-local exact-topic fan-out published in 0.2.x.
 *
 * @deprecated Inject the {@code InvalidationPublisher} and {@code InvalidationSubscriber}
 *     interfaces, or use {@link ExactTopicFanout} directly outside Spring applications.
 */
@Deprecated(since = "0.3.0", forRemoval = false)
public final class InMemoryUpdateBroker {
    private final ExactTopicFanout delegate = new ExactTopicFanout(ignored -> { });

    public InMemoryUpdateBroker() { }

    public void publish(InvalidationEvent event) {
        delegate.publish(event);
    }

    public Subscription subscribe(Set<String> topics, Consumer<InvalidationEvent> consumer) {
        return delegate.subscribe(topics, consumer);
    }
}
