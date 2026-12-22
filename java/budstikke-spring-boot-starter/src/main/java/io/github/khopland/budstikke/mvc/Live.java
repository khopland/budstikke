package io.github.khopland.budstikke.mvc;

import io.github.khopland.budstikke.LiveHub;
import io.github.khopland.budstikke.Tags;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Makes HTTP queries live: declare what a query reads, and invalidate what a write changes.
 *
 * <pre>{@code
 * @GetMapping("/api/lists/{id}/todos")
 * List<Todo> todos(@PathVariable long id) {
 *     live.reads("list:" + id);
 *     return repo.todos(id);
 * }
 *
 * @PostMapping("/api/lists/{id}/todos") @Transactional
 * Todo add(@PathVariable long id, @RequestBody NewTodo body) {
 *     var todo = repo.insert(id, body);
 *     live.invalidate("list:" + id);   // published after commit, dropped on rollback
 *     return todo;
 * }
 * }</pre>
 */
public final class Live {
    /** Response header listing the tags a query read. */
    public static final String TAGS_HEADER = "Live-Tags";
    /** Response header carrying the signed token for {@link #TAGS_HEADER}. */
    public static final String TOKEN_HEADER = "Live-Token";
    /** Response header listing the tags a write invalidated. */
    public static final String INVALIDATED_HEADER = "Live-Invalidated";

    private static final Logger LOG = LoggerFactory.getLogger(Live.class);
    private static final String READS = Live.class.getName() + ".reads";
    private static final String INVALIDATED = Live.class.getName() + ".invalidated";

    private final LiveHub hub;
    private final LiveSubjectResolver subjects;
    private final Clock clock;
    private final BridgeMetrics metrics;

    public Live(LiveHub hub, LiveSubjectResolver subjects, Clock clock) {
        this(hub, subjects, clock, BridgeMetrics.NONE);
    }

    Live(LiveHub hub, LiveSubjectResolver subjects, Clock clock, BridgeMetrics metrics) {
        this.hub = hub;
        this.subjects = subjects;
        this.clock = clock;
        this.metrics = metrics;
    }

    /**
     * Declares that the current HTTP response read {@code tags}. Sets the {@code Live-Tags} and
     * {@code Live-Token} headers, so call it before the response body is written. Calls accumulate.
     *
     * @throws IllegalStateException outside an HTTP request
     */
    public void reads(String... tags) { reads(Arrays.asList(tags)); }

    /** See {@link #reads(String...)}. */
    public void reads(Collection<String> tags) {
        var normalized = Tags.normalize(tags);
        var attributes = currentRequest();
        if (attributes == null) throw new IllegalStateException("Live.reads() must be called while handling an HTTP request");
        var request = attributes.getRequest();
        var all = accumulate(request, READS, normalized);
        var response = attributes.getResponse();
        if (!writable(response, TAGS_HEADER)) return;
        var startedAt = request.getAttribute(LiveRequestFilter.STARTED_AT) instanceof Instant instant ? instant : clock.instant();
        response.setHeader(TAGS_HEADER, String.join(" ", all));
        response.setHeader(TOKEN_HEADER, hub.token(all, subjects.subject(request), startedAt));
    }

    /**
     * Invalidates {@code tags} on every node. Inside a transaction they are published once, after it
     * commits, and dropped if it rolls back; outside one they are published at once. During an HTTP
     * request the {@code Live-Invalidated} header tells the calling client right away.
     */
    public void invalidate(String... tags) { invalidate(Arrays.asList(tags)); }

    /** See {@link #invalidate(String...)}. */
    public void invalidate(Collection<String> tags) {
        var normalized = Tags.normalize(tags);
        if (normalized.isEmpty()) return;
        var attributes = currentRequest();
        if (attributes != null) {
            var all = accumulate(attributes.getRequest(), INVALIDATED, normalized);
            var response = attributes.getResponse();
            if (writable(response, INVALIDATED_HEADER)) response.setHeader(INVALIDATED_HEADER, String.join(" ", all));
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            pendingForTransaction().addAll(normalized);
        } else {
            publish(normalized);
        }
    }

    /** Synchronizations are scoped to the current transaction, so a REQUIRES_NEW transaction gets its own. */
    private Set<String> pendingForTransaction() {
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations())
            if (synchronization instanceof PendingInvalidations pending && pending.owner() == this) return pending.tags();
        var pending = new PendingInvalidations(this, new LinkedHashSet<>());
        TransactionSynchronizationManager.registerSynchronization(pending);
        return pending.tags();
    }

    /** Identity equality on purpose: Spring keeps synchronizations in a set, and the tags change. */
    private static final class PendingInvalidations implements TransactionSynchronization {
        private final Live owner;
        private final Set<String> tags;
        private PendingInvalidations(Live owner, Set<String> tags) { this.owner = owner; this.tags = tags; }
        Live owner() { return owner; }
        Set<String> tags() { return tags; }
        @Override public void afterCommit() { publishPending(); }
        /**
         * Catches tags added by other after-commit callbacks, such as {@code @TransactionalEventListener}
         * methods, and commits whose outcome is unknown: an extra refetch is cheaper than stale data.
         */
        @Override public void afterCompletion(int status) { if (status != STATUS_ROLLED_BACK) publishPending(); }
        private void publishPending() {
            if (tags.isEmpty()) return;
            var ready = Set.copyOf(tags);
            tags.clear();
            owner.publish(ready);
        }
    }

    private void publish(Set<String> tags) {
        try {
            hub.publish(tags);
            metrics.published();
        } catch (RuntimeException failure) {
            // Delivery is best effort and the write already committed: never fail the caller for it.
            metrics.publishFailed();
            LOG.warn("Could not publish invalidation of {}: {}", tags, failure.getMessage());
        }
    }

    private static Set<String> accumulate(HttpServletRequest request, String attribute, Set<String> tags) {
        @SuppressWarnings("unchecked")
        var all = (Set<String>) request.getAttribute(attribute);
        if (all == null) {
            all = new TreeSet<>();
            request.setAttribute(attribute, all);
        }
        all.addAll(tags);
        return all;
    }

    private static boolean writable(HttpServletResponse response, String header) {
        if (response == null) return false;
        if (!response.isCommitted()) return true;
        LOG.debug("Response already committed; cannot set {}", header);
        return false;
    }

    private static ServletRequestAttributes currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes ? attributes : null;
    }
}
