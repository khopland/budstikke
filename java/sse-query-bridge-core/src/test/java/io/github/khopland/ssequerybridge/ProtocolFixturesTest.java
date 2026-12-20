package io.github.khopland.ssequerybridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Runs the shared, language-neutral token vectors in {@code protocol/fixtures/v2.json}. */
class ProtocolFixturesTest {
    static final JsonNode FIXTURES = new ObjectMapper().readTree(Path.of("../../protocol/fixtures/v2.json").toFile());

    @TestFactory
    Iterable<DynamicTest> signsAndVerifiesTokenVectors() {
        var tests = new ArrayList<DynamicTest>();
        for (var vector : FIXTURES.get("tokens")) {
            tests.add(DynamicTest.dynamicTest(vector.get("name").asString(), () -> {
                var tokens = tokens(vector);
                var tags = new ArrayList<String>();
                vector.get("tags").forEach(tag -> tags.add(tag.asString()));
                var readAt = Instant.ofEpochMilli(vector.get("readAtMillis").asLong());
                var subject = vector.get("subject").asString();

                assertThat(tokens.sign(tags, subject, readAt)).isEqualTo(vector.get("token").asString());
                assertThat(tokens.verify(vector.get("token").asString(), subject, readAt))
                    .hasValue(new TagTokens.Verified(new HashSet<>(tags), readAt));
            }));
        }
        return tests;
    }

    @TestFactory
    Iterable<DynamicTest> rejectsInvalidTokenVectors() {
        var tokens = tokens(FIXTURES.get("tokens").get(0));
        var tests = new ArrayList<DynamicTest>();
        for (var vector : FIXTURES.get("invalidTokens")) {
            tests.add(DynamicTest.dynamicTest(vector.get("name").asString(), () -> assertThat(tokens.verify(
                vector.get("token").asString(), vector.get("subject").asString(),
                Instant.ofEpochMilli(vector.get("nowMillis").asLong()))).isEmpty()));
        }
        return tests;
    }

    private static TagTokens tokens(JsonNode vector) {
        return new TagTokens(vector.get("secret").asString().getBytes(StandardCharsets.UTF_8),
            Duration.ofMillis(vector.get("ttlMillis").asLong()), 64);
    }
}
