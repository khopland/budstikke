package io.github.khopland.budstikke;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TagTokensTest {
    static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    static final Instant READ_AT = Instant.parse("2026-12-20T12:00:00Z");
    final TagTokens tokens = new TagTokens(SECRET, Duration.ofHours(12), 64);

    @Test
    void roundTripsTagsAndReadTimeForTheSameSubject() {
        var token = tokens.sign(List.of("list:42", "todo:7", "list:42"), "alice", READ_AT);

        var verified = tokens.verify(token, "alice", READ_AT.plusSeconds(1));

        assertThat(verified).hasValueSatisfying(value -> {
            assertThat(value.tags()).containsExactlyInAnyOrder("list:42", "todo:7");
            assertThat(value.readAt()).isEqualTo(READ_AT);
        });
    }

    @Test
    void payloadIsSortedAndReadable() {
        var token = tokens.sign(Set.of("b", "a"), "alice", READ_AT);
        var payload = new String(Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))), StandardCharsets.UTF_8);

        assertThat(payload).isEqualTo("2|" + READ_AT.toEpochMilli() + "|" + READ_AT.plus(Duration.ofHours(12)).toEpochMilli() + "|a b");
    }

    @Test
    void rejectsAnotherSubjectAnExpiredTokenAndTampering() {
        var token = tokens.sign(Set.of("list:42"), "alice", READ_AT);

        assertThat(tokens.verify(token, "mallory", READ_AT)).isEmpty();
        assertThat(tokens.verify(token, "", READ_AT)).isEmpty();
        assertThat(tokens.verify(token, "alice", READ_AT.plus(Duration.ofHours(12)))).isEmpty();

        var forged = Base64.getUrlEncoder().withoutPadding().encodeToString(
            ("2|" + READ_AT.toEpochMilli() + "|9999999999999|list:43").getBytes(StandardCharsets.UTF_8));
        assertThat(tokens.verify(forged + token.substring(token.indexOf('.')), "alice", READ_AT)).isEmpty();
    }

    @Test
    void rejectsAnotherSecret() {
        var other = new TagTokens("ffffffffffffffffffffffffffffffff".getBytes(StandardCharsets.UTF_8), Duration.ofHours(1), 64);
        assertThat(other.verify(tokens.sign(Set.of("a"), "alice", READ_AT), "alice", READ_AT)).isEmpty();
    }

    @Test
    void rejectsMalformedTokens() {
        for (var token : new String[] {null, "", ".", "abc", "a.b.c", "!!!.???", "YQ.YQ"})
            assertThat(tokens.verify(token, "alice", READ_AT)).as(String.valueOf(token)).isEmpty();
    }

    @Test
    void validatesInput() {
        assertThatThrownBy(() -> new TagTokens(new byte[31], Duration.ofHours(1), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tokens.sign(Set.of(), "alice", READ_AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tokens.sign(Set.of("has space"), "alice", READ_AT)).isInstanceOf(IllegalArgumentException.class);
        var small = new TagTokens(SECRET, Duration.ofHours(1), 1);
        assertThatThrownBy(() -> small.sign(Set.of("a", "b"), "alice", READ_AT)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void refusesToSignATokenThatWouldBeTooLongToVerify() {
        var wide = new TagTokens(SECRET, Duration.ofHours(1), 1_000);
        var tags = java.util.stream.IntStream.range(0, 200).mapToObj(i -> "t" + i + "x".repeat(100)).toList();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> wide.sign(tags, "alice", Instant.EPOCH))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too long");
    }

}
