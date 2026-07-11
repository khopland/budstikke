package com.github.khopland.ssequerybridge;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** A transport-neutral cache invalidation event. */
public record UpdateEvent(String id, String topic, List<QueryKey> queryKeys, Instant occurredAt) {
    public UpdateEvent {
        if (Objects.requireNonNull(id, "id").isBlank()) throw new IllegalArgumentException("id cannot be blank");
        if (Objects.requireNonNull(topic, "topic").isBlank()) throw new IllegalArgumentException("topic cannot be blank");
        if (!topic.equals(topic.trim())) throw new IllegalArgumentException("topic cannot have leading or trailing whitespace");
        if (topic.indexOf(',') >= 0) throw new IllegalArgumentException("topic cannot contain a comma");
        Objects.requireNonNull(queryKeys, "queryKeys");
        if (queryKeys.isEmpty()) throw new IllegalArgumentException("queryKeys cannot be empty");
        queryKeys = List.copyOf(queryKeys);
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
