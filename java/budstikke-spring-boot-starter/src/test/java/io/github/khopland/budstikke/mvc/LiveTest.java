package io.github.khopland.budstikke.mvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.khopland.budstikke.InMemoryBus;
import io.github.khopland.budstikke.LiveHub;
import io.github.khopland.budstikke.LiveSink;
import io.github.khopland.budstikke.TagTokens;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class LiveTest {
    static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final InMemoryBus bus = new InMemoryBus();
    final List<Set<String>> published = new ArrayList<>();
    final LiveHub hub = LiveHub.builder(bus, SECRET).clock(clock).build();
    final Live live = new Live(hub, LiveSubjectResolver.principalName(), clock);
    final MockHttpServletRequest request = new MockHttpServletRequest();
    final MockHttpServletResponse response = new MockHttpServletResponse();
    { bus.subscribe(published::add); }

    @AfterEach void reset() { RequestContextHolder.resetRequestAttributes(); }

    @Test
    void readsSetsAccumulatedTagsAndATokenStampedWithRequestStart() {
        bind();
        request.setUserPrincipal(() -> "alice");
        request.setAttribute(LiveRequestFilter.STARTED_AT, NOW.minusMillis(40));

        live.reads("list:42");
        live.reads("todo:7", "list:42");

        assertThat(response.getHeader(Live.TAGS_HEADER)).isEqualTo("list:42 todo:7");
        var verified = new TagTokens(SECRET, Duration.ofHours(12), 64).verify(response.getHeader(Live.TOKEN_HEADER), "alice", NOW);
        assertThat(verified).hasValueSatisfying(value -> {
            assertThat(value.tags()).containsExactlyInAnyOrder("list:42", "todo:7");
            assertThat(value.readAt()).isEqualTo(NOW.minusMillis(40));
        });
    }

    @Test
    void readsOutsideARequestFailsLoudly() {
        assertThatThrownBy(() -> live.reads("list:42")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> { bind(); live.reads("bad tag"); }).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invalidateOutsideATransactionPublishesAtOnceAndSetsTheHeader() {
        bind();
        live.invalidate("list:42");
        live.invalidate("list:1");

        assertThat(published).containsExactly(Set.of("list:42"), Set.of("list:1"));
        assertThat(response.getHeader(Live.INVALIDATED_HEADER)).isEqualTo("list:1 list:42");
    }

    @Test
    void invalidateInsideATransactionPublishesOnceAfterCommit() {
        var tx = new TransactionTemplate(new FakeTransactionManager());
        tx.executeWithoutResult(status -> {
            live.invalidate("list:42");
            live.invalidate("list:42", "todo:7");
            assertThat(published).isEmpty();
        });
        assertThat(published).containsExactly(Set.of("list:42", "todo:7"));
    }

    @Test
    void invalidateFromAnAfterCommitCallbackIsPublished() {
        for (boolean earlier : new boolean[] {false, true}) {
            published.clear();
            new TransactionTemplate(new FakeTransactionManager()).executeWithoutResult(status -> {
                if (earlier) live.invalidate("during");
                // What @TransactionalEventListener does: Spring still reports synchronization as active here.
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() { live.invalidate("after-commit"); }
                });
            });
            assertThat(published).isEqualTo(earlier
                ? List.of(Set.of("during"), Set.of("after-commit")) : List.of(Set.of("after-commit")));
        }
    }

    @Test
    void aCommitWithAnUnknownOutcomeStillPublishes() {
        var manager = new FakeTransactionManager();
        manager.failCommit = true;
        assertThatThrownBy(() -> new TransactionTemplate(manager).executeWithoutResult(status -> live.invalidate("list:42")))
            .hasMessageContaining("connection lost");
        assertThat(published).containsExactly(Set.of("list:42"));
    }

    @Test
    void rolledBackTransactionsPublishNothing() {
        var tx = new TransactionTemplate(new FakeTransactionManager());
        tx.executeWithoutResult(status -> { live.invalidate("list:42"); status.setRollbackOnly(); });
        assertThat(published).isEmpty();
    }

    @Test
    void requiresNewTransactionsPublishOnTheirOwnCommit() {
        var manager = new FakeTransactionManager();
        var outer = new TransactionTemplate(manager);
        var inner = new TransactionTemplate(manager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        outer.executeWithoutResult(status -> {
            live.invalidate("outer");
            inner.executeWithoutResult(nested -> live.invalidate("inner"));
            assertThat(published).containsExactly(Set.of("inner"));
            status.setRollbackOnly();
        });
        assertThat(published).containsExactly(Set.of("inner"));
    }

    @Test
    void aFailingBusNeverFailsTheCaller() {
        var broken = new io.github.khopland.budstikke.LiveBus() {
            @Override public void publish(Set<String> tags) { throw new IllegalStateException("down"); }
            @Override public io.github.khopland.budstikke.Subscription subscribe(java.util.function.Consumer<Set<String>> l) { return () -> {}; }
        };
        var failing = new Live(LiveHub.builder(broken, SECRET).build(), LiveSubjectResolver.principalName(), clock);
        failing.invalidate("list:42");
    }

    @Test
    void endToEndTheTokenFromReadsSubscribesAndReceivesInvalidate() {
        bind();
        request.setAttribute(LiveRequestFilter.STARTED_AT, NOW);
        live.reads("list:42");
        var events = new ArrayList<String>();
        hub.open(List.of(response.getHeader(Live.TOKEN_HEADER)), List.of(), "", new LiveSink() {
            @Override public void ready(int rejected) { events.add("ready:" + rejected); }
            @Override public void invalidate(Set<String> tags) { events.addAll(tags); }
        });
        assertThat(events).first().isEqualTo("ready:0");
        events.clear(); // The hub just started, so opening the stream also reported the tag stale.
        live.invalidate("list:42");
        assertThat(events).containsExactly("list:42");
    }

    private void bind() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
    }
}
