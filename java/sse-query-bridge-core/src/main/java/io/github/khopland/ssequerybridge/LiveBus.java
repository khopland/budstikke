package io.github.khopland.ssequerybridge;

import java.util.Set;
import java.util.function.Consumer;

/**
 * Broadcasts invalidated tags to every node, this one included.
 *
 * <p>Every subscriber on every node receives every published set. Delivery is best effort: an
 * implementation may lose or duplicate a set, but must not deliver a set before it was published.
 * Implement this to carry invalidations over a transport of your own.
 */
public interface LiveBus {
    /** Sends {@code tags} to every node. Called after the writing transaction committed. */
    void publish(Set<String> tags);

    /** Receives every set published on any node, until the returned subscription is closed. */
    Subscription subscribe(Consumer<Set<String>> listener);
}
