package com.github.khopland.ssequerybridge.mvc;

import com.github.khopland.ssequerybridge.UpdateEvent;
import com.github.khopland.ssequerybridge.UpdateEventPublisher;
import com.github.khopland.ssequerybridge.UpdateEventSubscriber;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Process-local fan-out for applications running a single server instance. */
public final class InMemoryUpdateBroker implements UpdateEventPublisher, UpdateEventSubscriber {
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    @Override public void publish(UpdateEvent event) {
        for (var listener : listeners) {
            if (listener.topics().isEmpty() || listener.topics().contains(event.topic())) {
                listener.consumer().accept(event);
            }
        }
    }

    @Override public Subscription subscribe(Set<String> topics, Consumer<UpdateEvent> consumer) {
        var listener = new Listener(Set.copyOf(topics), consumer);
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    int subscriberCount() { return listeners.size(); }
    private record Listener(Set<String> topics, Consumer<UpdateEvent> consumer) {}
}
