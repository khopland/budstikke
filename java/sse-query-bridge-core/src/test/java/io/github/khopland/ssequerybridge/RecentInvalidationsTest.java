package io.github.khopland.ssequerybridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RecentInvalidationsTest {
    static final Instant START = Instant.parse("2026-12-20T12:00:00Z");

    @Test
    void reportsTagsInvalidatedAfterSince() {
        var recent = new RecentInvalidations(START, Duration.ofSeconds(60), 100);
        recent.record(Set.of("a"), START.plusSeconds(5));
        recent.record(Set.of("b"), START.plusSeconds(10));

        assertThat(recent.invalidatedSince(Set.of("a", "b", "c"), START.plusSeconds(7), START.plusSeconds(11)))
            .hasValue(Set.of("b"));
        assertThat(recent.invalidatedSince(Set.of("a", "b"), START.plusSeconds(1), START.plusSeconds(11)))
            .hasValue(Set.of("a", "b"));
    }

    @Test
    void cannotAnswerBeforeStartOrBeyondTheWindow() {
        var recent = new RecentInvalidations(START, Duration.ofSeconds(60), 100);

        assertThat(recent.invalidatedSince(Set.of("a"), START.minusMillis(1), START)).isEmpty();
        assertThat(recent.invalidatedSince(Set.of("a"), START.plusSeconds(1), START.plusSeconds(62))).isEmpty();
        assertThat(recent.invalidatedSince(Set.of("a"), START.plusSeconds(3), START.plusSeconds(62))).hasValue(Set.of());
    }

    @Test
    void forgettingAnEntryForSizeRaisesTheHorizon() {
        var recent = new RecentInvalidations(START, Duration.ofSeconds(60), 2);
        recent.record(Set.of("a"), START.plusSeconds(1));
        recent.record(Set.of("b"), START.plusSeconds(2));
        recent.record(Set.of("c"), START.plusSeconds(3));

        assertThat(recent.horizon()).isEqualTo(START.plusSeconds(1));
        assertThat(recent.invalidatedSince(Set.of("a"), START.plusMillis(500), START.plusSeconds(3))).isEmpty();
        assertThat(recent.invalidatedSince(Set.of("a", "c"), START.plusSeconds(1), START.plusSeconds(3))).hasValue(Set.of("c"));
    }

    @Test
    void reinvalidatingATagKeepsItAlive() {
        var recent = new RecentInvalidations(START, Duration.ofSeconds(60), 2);
        recent.record(Set.of("a"), START.plusSeconds(1));
        recent.record(Set.of("b"), START.plusSeconds(2));
        recent.record(Set.of("a"), START.plusSeconds(3));
        recent.record(Set.of("c"), START.plusSeconds(4));

        assertThat(recent.invalidatedSince(Set.of("a", "b", "c"), START.plusSeconds(2), START.plusSeconds(4)))
            .hasValue(Set.of("a", "c"));
    }
}
