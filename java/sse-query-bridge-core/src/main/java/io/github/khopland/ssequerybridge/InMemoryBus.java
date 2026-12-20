package io.github.khopland.ssequerybridge;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A {@link LiveBus} for a single node: delivers synchronously to the subscribers in this JVM. */
public final class InMemoryBus implements LiveBus {
    private static final Logger LOG = LoggerFactory.getLogger(InMemoryBus.class);
    private final CopyOnWriteArrayList<Consumer<Set<String>>> listeners = new CopyOnWriteArrayList<>();

    @Override
    public void publish(Set<String> tags) {
        var copy = Set.copyOf(tags);
        if (copy.isEmpty()) return;
        for (var listener : listeners) {
            try {
                listener.accept(copy);
            } catch (RuntimeException failure) {
                LOG.warn("Live bus listener failed", failure);
            }
        }
    }

    @Override
    public Subscription subscribe(Consumer<Set<String>> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }
}
