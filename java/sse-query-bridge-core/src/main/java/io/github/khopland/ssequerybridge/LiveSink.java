package io.github.khopland.ssequerybridge;

import java.util.Set;

/** Receives the events of one stream from {@link LiveHub}. Implementations must not block. */
public interface LiveSink {
    /** Called once, before any invalidation. {@code rejected} counts invalid tokens. */
    void ready(int rejected);

    /** Called with tags the stream subscribed to that may be stale. May be called from any thread. */
    void invalidate(Set<String> tags);
}
