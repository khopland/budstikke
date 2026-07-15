package io.github.khopland.ssequerybridge;

import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/** A version 1 cache-staleness hint for one exact topic. */
public record InvalidationEvent(int version, String id, String topic, Instant occurredAt) {
    public static final int VERSION = 1;
    private static final Pattern TOPIC = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");

    public InvalidationEvent {
        if (version != VERSION) throw new IllegalArgumentException("Unsupported protocol version: " + version);
        if (Objects.requireNonNull(id, "id").isBlank() || id.length() > 128) {
            throw new IllegalArgumentException("id must contain 1 to 128 non-blank characters");
        }
        if (!isValidTopic(Objects.requireNonNull(topic, "topic"))) {
            throw new IllegalArgumentException("topic does not match the protocol grammar");
        }
        Objects.requireNonNull(occurredAt, "occurredAt");
    }

    static boolean isValidTopic(String topic) {
        return topic != null && TOPIC.matcher(topic).matches();
    }
}
