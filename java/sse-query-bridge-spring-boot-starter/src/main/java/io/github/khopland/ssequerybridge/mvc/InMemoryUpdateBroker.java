package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.Subscription;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Process-local exact-topic fan-out for single-instance applications. */
public final class InMemoryUpdateBroker {
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    public void publish(InvalidationEvent event) {
        for (var listener : listeners) {
            if (listener.topics().contains(event.topic())) listener.consumer().accept(event);
        }
    }

    public Subscription subscribe(Set<String> topics, Consumer<InvalidationEvent> consumer) {
        var listener = new Listener(Set.copyOf(topics), consumer);
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    int subscriberCount() { return listeners.size(); }
    private record Listener(Set<String> topics, Consumer<InvalidationEvent> consumer) {}
}
