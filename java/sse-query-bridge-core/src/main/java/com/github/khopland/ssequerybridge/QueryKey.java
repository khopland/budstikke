package com.github.khopland.ssequerybridge;

import java.util.List;
import java.util.Objects;

/** A TanStack Query key represented as JSON-compatible segments. */
public record QueryKey(List<Object> segments) {
    public QueryKey {
        Objects.requireNonNull(segments, "segments");
        if (segments.isEmpty()) throw new IllegalArgumentException("A query key cannot be empty");
        segments = List.copyOf(segments);
    }

    public static QueryKey of(Object... segments) {
        return new QueryKey(List.of(segments));
    }
}
