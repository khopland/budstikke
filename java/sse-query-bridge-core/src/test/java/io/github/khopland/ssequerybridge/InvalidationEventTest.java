package io.github.khopland.ssequerybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class InvalidationEventTest {
    @Test
    void acceptsCanonicalFixture() throws IOException {
        var fixture = Files.readString(Path.of("..", "..", "protocol", "fixtures", "v1.json"));
        var event = new InvalidationEvent(
                1, "1740000000000-1", "tenant:acme/orders", Instant.parse("2026-07-12T20:00:00Z"));

        assertThat(fixture).contains(
                "\"id\": \"" + event.id() + "\"",
                "\"topic\": \"" + event.topic() + "\"",
                "\"occurredAt\": \"" + event.occurredAt() + "\"");
    }

    @Test
    void rejectsInvalidProtocolValues() {
        assertThatIllegalArgumentException().isThrownBy(() -> event(2, "event-1", "orders"));
        assertThatIllegalArgumentException().isThrownBy(() -> event(1, " ", "orders"));
        assertThatIllegalArgumentException().isThrownBy(() -> event(1, "x".repeat(129), "orders"));
        assertThatIllegalArgumentException().isThrownBy(() -> event(1, "event-1", "customer email@example.com"));
        assertThatIllegalArgumentException().isThrownBy(() -> event(1, "event-1", "x".repeat(129)));
        assertThatNullPointerException().isThrownBy(() -> new InvalidationEvent(1, "event-1", "orders", null));
    }

    private static InvalidationEvent event(int version, String id, String topic) {
        return new InvalidationEvent(version, id, topic, Instant.EPOCH);
    }
}
