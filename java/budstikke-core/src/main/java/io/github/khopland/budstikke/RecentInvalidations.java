package io.github.khopland.budstikke;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Remembers when each tag was last invalidated, for a bounded window, so a new stream can be caught
 * up on invalidations that happened between a query's read and its subscription.
 */
final class RecentInvalidations {
    private final Duration window;
    private final int maxEntries;
    /** Insertion-ordered by last invalidation, oldest first: re-invalidating a tag moves it to the end. */
    private final LinkedHashMap<String, Instant> lastInvalidated = new LinkedHashMap<>();
    private Instant horizon;

    RecentInvalidations(Instant startedAt, Duration window, int maxEntries) {
        this.horizon = Objects.requireNonNull(startedAt, "startedAt");
        if (window == null || window.isNegative() || window.isZero()) throw new IllegalArgumentException("window must be positive");
        if (maxEntries < 1) throw new IllegalArgumentException("maxEntries must be positive");
        this.window = window;
        this.maxEntries = maxEntries;
    }

    synchronized void record(Set<String> tags, Instant at) {
        for (var tag : tags) {
            lastInvalidated.remove(tag);
            lastInvalidated.put(tag, at);
        }
        evict(at);
    }

    /**
     * Returns the tags among {@code tags} invalidated after {@code since}, or empty when {@code since}
     * is before the horizon, meaning this node cannot know.
     */
    synchronized Optional<Set<String>> invalidatedSince(Set<String> tags, Instant since, Instant now) {
        evict(now);
        if (since.isBefore(horizon)) return Optional.empty();
        var stale = new HashSet<String>();
        for (var tag : tags) {
            var at = lastInvalidated.get(tag);
            if (at != null && at.isAfter(since)) stale.add(tag);
        }
        return Optional.of(stale);
    }

    /** Forgets everything before {@code at}: this node can no longer vouch for that time. */
    synchronized void reset(Instant at) {
        lastInvalidated.clear();
        if (at.isAfter(horizon)) horizon = at;
    }

    synchronized Instant horizon() { return horizon; }

    private void evict(Instant now) {
        var cutoff = now.minus(window);
        if (cutoff.isAfter(horizon)) horizon = cutoff;
        var entries = lastInvalidated.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<String, Instant> oldest = entries.next();
            boolean expired = !oldest.getValue().isAfter(cutoff);
            if (!expired && lastInvalidated.size() <= maxEntries) break;
            if (oldest.getValue().isAfter(horizon)) horizon = oldest.getValue();
            entries.remove();
        }
    }
}
