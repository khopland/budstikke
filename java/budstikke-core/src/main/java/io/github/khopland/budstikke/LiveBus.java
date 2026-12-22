package io.github.khopland.budstikke;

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
    /**
     * Sends {@code tags} to every node. Called after the writing transaction committed, on the thread
     * that made the write, so it must not wait for a slow or unreachable broker.
     */
    void publish(Set<String> tags);

    /** Receives every set published on any node, until the returned subscription is closed. */
    Subscription subscribe(Consumer<Set<String>> listener);

    /**
     * Calls {@code listener} after this node may have missed sets published by other nodes, such as
     * when the connection to a broker is restored. {@link LiveHub} then treats every subscribed tag as
     * stale. The default never reports a gap, which is right for a bus that cannot lose sets.
     */
    default Subscription subscribeGaps(Runnable listener) {
        return () -> {};
    }
}
