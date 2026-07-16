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
        if (!isValidId(Objects.requireNonNull(id, "id"))) {
            throw new IllegalArgumentException("id must contain 1 to 128 non-blank characters without CR, LF, or NUL");
        }
        if (!isValidTopic(Objects.requireNonNull(topic, "topic"))) {
            throw new IllegalArgumentException("topic does not match the protocol grammar");
        }
        int year = Objects.requireNonNull(occurredAt, "occurredAt").atOffset(java.time.ZoneOffset.UTC).getYear();
        if (year < 0 || year > 9_999) throw new IllegalArgumentException("occurredAt must use a four-digit UTC year");
    }

    static boolean isValidTopic(String topic) {
        return topic != null && TOPIC.matcher(topic).matches();
    }

    private static boolean isValidId(String id) {
        return !id.isBlank() && id.length() <= 128
                && id.indexOf('\r') < 0 && id.indexOf('\n') < 0 && id.indexOf('\0') < 0;
    }
}
