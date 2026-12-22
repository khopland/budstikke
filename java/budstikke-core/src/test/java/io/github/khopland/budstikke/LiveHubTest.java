package io.github.khopland.budstikke;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LiveHubTest {
    static final Instant START = Instant.parse("2026-12-20T12:00:00Z");
    final MutableClock clock = new MutableClock(START);
    final InMemoryBus bus = new InMemoryBus();
    final LiveHub hub = LiveHub.builder(bus, TagTokensTest.SECRET).clock(clock).build();

    /** Long enough that the handover window does not reach back past the start of the node. */
    @org.junit.jupiter.api.BeforeEach void hasRunForAWhile() { clock.advance(Duration.ofSeconds(10)); }

    @Test
    void deliversLiveInvalidationsForSubscribedTagsOnly() {
        var token = hub.token(Set.of("list:42"), "alice", clock.instant());
        var sink = new RecordingSink();
        var subscription = hub.open(List.of(token), List.of(), "alice", sink);

        hub.publish(Set.of("list:42", "list:43"));
        hub.publish(Set.of("list:43"));

        assertThat(sink.events).containsExactly("ready:0", "list:42");
        subscription.close();
        hub.publish(Set.of("list:42"));
        assertThat(sink.events).hasSize(2);
        assertThat(hub.streamCount()).isZero();
    }

    @Test
    void catchesUpAWriteThatLandedBetweenReadAndSubscribe() {
        clock.advance(Duration.ofSeconds(10));
        hub.publish(Set.of("list:43")); // before the read: not stale
        clock.advance(Duration.ofSeconds(10));
        var readAt = clock.instant();
        clock.advance(Duration.ofMillis(5));
        hub.publish(Set.of("list:42")); // commits while the query response is in flight
        clock.advance(Duration.ofMillis(50));
        var token = hub.token(Set.of("list:42", "list:43"), "alice", readAt);

        var sink = new RecordingSink();
        hub.open(List.of(), List.of(token), "alice", sink);

        assertThat(sink.events).containsExactly("ready:0", "list:42");
    }

    @Test
    void coveredTokensAreCaughtUpOnlyOnWhatTheOldStreamMayStillHold() {
        var token = hub.token(Set.of("list:42", "list:43"), "alice", clock.instant());
        clock.advance(Duration.ofSeconds(5));
        hub.publish(Set.of("list:42")); // the old stream delivered this long ago
        clock.advance(Duration.ofSeconds(3));
        hub.publish(Set.of("list:43")); // may still be waiting there when the client closes it
        clock.advance(Duration.ofMillis(5));

        var sink = new RecordingSink();
        hub.open(List.of(token), List.of(), "alice", sink);

        assertThat(sink.events).containsExactly("ready:0", "list:43");
    }

    @Test
    void writesWithinClockSkewBeforeTheReadAreCaughtUp() {
        clock.advance(Duration.ofSeconds(10));
        hub.publish(Set.of("list:42"));
        clock.advance(Duration.ofSeconds(1));
        var token = hub.token(Set.of("list:42"), "alice", clock.instant()); // read on a node whose clock runs ahead

        var sink = new RecordingSink();
        hub.open(List.of(), List.of(token), "alice", sink);

        assertThat(sink.events).containsExactly("ready:0", "list:42");
    }

    @Test
    void tokensOlderThanTheHorizonAreStale() {
        var token = hub.token(Set.of("list:42"), "alice", START.minusSeconds(30)); // read before this node started

        var sink = new RecordingSink();
        hub.open(List.of(), List.of(token), "alice", sink);

        assertThat(sink.events).containsExactly("ready:0", "list:42");

        clock.advance(Duration.ofMinutes(5));
        var old = hub.token(Set.of("list:43"), "alice", clock.instant().minusSeconds(90));
        var second = new RecordingSink();
        hub.open(List.of(), List.of(old), "alice", second);
        assertThat(second.events).containsExactly("ready:0", "list:43");
    }

    @Test
    void invalidTokensAreRejectedAndTheirClaimedTagsReportedStale() {
        var foreign = hub.token(Set.of("list:7"), "mallory", clock.instant());
        var valid = hub.token(Set.of("list:42"), "alice", clock.instant());

        var sink = new RecordingSink();
        hub.open(List.of(valid), List.of(foreign, "garbage"), "alice", sink);
        hub.publish(Set.of("list:7"));

        assertThat(sink.events).containsExactly("ready:2", "list:7");
    }

    @Test
    void enforcesLimits() {
        var small = LiveHub.builder(new InMemoryBus(), TagTokensTest.SECRET).clock(clock)
            .maxTokensPerStream(1).maxTagsPerStream(2).build();
        var sink = new RecordingSink();

        assertThatThrownBy(() -> small.open(List.of(), List.of(), "alice", sink)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> small.open(List.of("a"), List.of("b"), "alice", sink)).isInstanceOf(IllegalArgumentException.class);
        var wide = small.token(Set.of("a", "b", "c"), "alice", clock.instant());
        assertThatThrownBy(() -> small.open(List.of(wide), List.of(), "alice", sink)).isInstanceOf(IllegalArgumentException.class);
        assertThat(sink.events).isEmpty();
    }

    @Test
    void aFailingSinkIsClosedWithoutAffectingOthers() {
        var token = hub.token(Set.of("a"), "alice", clock.instant());
        var healthy = new RecordingSink();
        hub.open(List.of(token), List.of(), "alice", new LiveSink() {
            @Override public void ready(int rejected) {}
            @Override public void invalidate(Set<String> tags) { throw new IllegalStateException("boom"); }
        });
        hub.open(List.of(token), List.of(), "alice", healthy);

        hub.publish(Set.of("a"));
        hub.publish(Set.of("a"));

        assertThat(healthy.events).containsExactly("ready:0", "a", "a");
        assertThat(hub.streamCount()).isEqualTo(1);
    }

    @Test
    void racingPublishersNeverSlipBetweenRegistrationAndCatchUp() throws Exception {
        clock.advance(Duration.ofSeconds(10));
        for (int round = 0; round < 200; round++) {
            var readAt = clock.instant();
            var token = hub.token(Set.of("race:" + round), "alice", readAt);
            var sink = new RecordingSink();
            String tag = "race:" + round;
            var publisher = Thread.ofPlatform().start(() -> hub.publish(Set.of(tag)));
            hub.open(List.of(), List.of(token), "alice", sink);
            publisher.join();
            assertThat(sink.events).as("round %d", round).contains(tag);
        }
    }

    @Test
    void aBusGapInvalidatesEveryOpenStreamAndMovesTheHorizon() {
        var gaps = new java.util.concurrent.CopyOnWriteArrayList<Runnable>();
        var gappy = new LiveBus() {
            @Override public void publish(Set<String> tags) { bus.publish(tags); }
            @Override public Subscription subscribe(java.util.function.Consumer<Set<String>> listener) { return bus.subscribe(listener); }
            @Override public Subscription subscribeGaps(Runnable listener) { gaps.add(listener); return () -> gaps.remove(listener); }
        };
        var gapHub = LiveHub.builder(gappy, TagTokensTest.SECRET).clock(clock).build();
        clock.advance(Duration.ofSeconds(10));
        var sink = new RecordingSink();
        gapHub.open(List.of(gapHub.token(Set.of("a", "b"), "alice", clock.instant())), List.of(), "alice", sink);
        var readBeforeGap = gapHub.token(Set.of("c"), "alice", clock.instant());

        clock.advance(Duration.ofSeconds(1));
        gaps.forEach(Runnable::run);
        assertThat(sink.events).containsExactly("ready:0", "a,b");

        var late = new RecordingSink();
        gapHub.open(List.of(), List.of(readBeforeGap), "alice", late);
        assertThat(late.events).as("read before the gap: cannot be vouched for").containsExactly("ready:0", "c");

        gapHub.close();
        assertThat(gaps).isEmpty();
    }

    @Test
    void openingWhileTheLastStreamOfATagClosesNeverLosesTheRegistration() throws Exception {
        for (int round = 0; round < 20_000; round++) {
            clock.advance(Duration.ofSeconds(3)); // so the previous round's write is not caught up
            var token = hub.token(Set.of("a"), "alice", clock.instant());
            var leaving = hub.open(List.of(token), List.of(), "alice", new RecordingSink());
            var sink = new RecordingSink();
            var barrier = new java.util.concurrent.CyclicBarrier(2);
            var closer = Thread.ofVirtual().start(() -> {
                try { barrier.await(); } catch (Exception failure) { throw new IllegalStateException(failure); }
                leaving.close();
            });
            barrier.await();
            var subscription = hub.open(List.of(token), List.of(), "alice", sink);
            closer.join();
            hub.publish(Set.of("a"));
            assertThat(sink.events).as("round %d", round).containsExactly("ready:0", "a");
            subscription.close();
        }
    }

    @Test
    void rejectedTokensReportEveryClaimedTagWhenTheTagLimitIsRaised() {
        var wide = LiveHub.builder(new InMemoryBus(), TagTokensTest.SECRET).clock(clock).maxTagsPerToken(100).build();
        var tags = java.util.stream.IntStream.range(0, 100).mapToObj(i -> "tag:" + i).collect(java.util.stream.Collectors.toSet());
        var sink = new RecordingSink();

        wide.open(List.of(), List.of(wide.token(tags, "mallory", clock.instant())), "alice", sink);

        assertThat(sink.events).hasSize(2).first().isEqualTo("ready:1");
        assertThat(sink.events.get(1).split(",")).containsExactlyInAnyOrderElementsOf(tags);
    }

    static final class RecordingSink implements LiveSink {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        @Override public void ready(int rejected) { events.add("ready:" + rejected); }
        @Override public void invalidate(Set<String> tags) { events.add(String.join(",", new java.util.TreeSet<>(tags))); }
    }
}
