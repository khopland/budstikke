package io.github.khopland.ssequerybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class InvalidationEventTest {
    private static final Set<String> TARGETS = Set.of("java-event", "browser-client");
    private static final String JAVA_EVENT = "java-event";

    @Test
    void executesCanonicalFixture() throws IOException {
        JsonNode fixture = new ObjectMapper().readTree(
                Files.readString(Path.of("..", "..", "protocol", "fixtures", "v1.json")));

        for (String outcome : List.of("valid", "invalid", "unsupported")) {
            for (JsonNode item : fixture.get(outcome)) {
                assertRecognizedTargets(item);
                if (!targets(item, JAVA_EVENT)) continue;
                if (outcome.equals("valid")) {
                    assertThatCode(() -> toEvent(item)).as(item.get("name").stringValue()).doesNotThrowAnyException();
                } else {
                    assertThatThrownBy(() -> toEvent(item)).as(item.get("name").stringValue())
                            .isInstanceOf(RuntimeException.class);
                }
            }
        }
    }

    private static void assertRecognizedTargets(JsonNode item) {
        JsonNode targets = item.get("targets");
        assertThat(targets).as(item.get("name").stringValue()).isNotNull();
        assertThat(targets.isArray()).as(item.get("name").stringValue()).isTrue();
        assertThat(targets).as(item.get("name").stringValue()).isNotEmpty();
        for (JsonNode target : targets)
            assertThat(TARGETS).as(item.get("name").stringValue()).contains(target.stringValue());
    }

    private static boolean targets(JsonNode item, String target) {
        for (JsonNode candidate : item.get("targets")) if (target.equals(candidate.stringValue())) return true;
        return false;
    }

    private static InvalidationEvent toEvent(JsonNode item) {
        JsonNode data = item.get("data");
        return new InvalidationEvent(
                data.get("version").asInt(),
                nullableText(data.get("id")),
                nullableText(data.get("topic")),
                data.get("occurredAt").isNull() ? null : Instant.parse(data.get("occurredAt").stringValue()));
    }

    private static String nullableText(JsonNode value) {
        return value == null || value.isNull() ? null : value.stringValue();
    }
}
