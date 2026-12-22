package io.github.khopland.budstikke;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The transport-neutral engine of protocol v2: signs tokens, publishes invalidations to the
 * {@link LiveBus}, and routes invalidations from the bus to the streams open on this node, catching
 * new streams up on what they missed.
 *
 * <p>Build one per node with {@link #builder(LiveBus, byte[])}.
 */
public final class LiveHub implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(LiveHub.class);

    private final LiveBus bus;
    private final TagTokens tokens;
    private final Clock clock;
    private final Duration clockSkew;
    private final Duration handoverWindow;
    private final int maxTokensPerStream;
    private final int maxTagsPerStream;
    private final RecentInvalidations recent;
    private final Map<String, Set<Stream>> streamsByTag = new ConcurrentHashMap<>();
    private final Subscription busSubscription;
    private final Subscription gapSubscription;
    private final AtomicBoolean closed = new AtomicBoolean();

    private LiveHub(Builder builder) {
        this.bus = builder.bus;
        this.clock = builder.clock;
        this.clockSkew = builder.clockSkew;
        this.handoverWindow = builder.handoverWindow;
        this.maxTokensPerStream = builder.maxTokensPerStream;
        this.maxTagsPerStream = builder.maxTagsPerStream;
        this.tokens = new TagTokens(builder.secret, builder.tokenTtl, builder.maxTagsPerToken);
        this.recent = new RecentInvalidations(clock.instant(), builder.catchUpWindow, builder.maxRememberedTags);
        this.busSubscription = bus.subscribe(this::received);
        this.gapSubscription = bus.subscribeGaps(this::gap);
    }

    public static Builder builder(LiveBus bus, byte[] secret) {
        return new Builder(bus, secret);
    }

    /** Signs a token for tags read by {@code subject} in a request that started at {@code readAt}. */
    public String token(Collection<String> tags, String subject, Instant readAt) {
        return tokens.sign(tags, subject, readAt);
    }

    /** Publishes {@code tags} to every node. Call it after the writing transaction committed. */
    public void publish(Collection<String> tags) {
        ensureOpen();
        var normalized = Tags.normalize(tags);
        if (!normalized.isEmpty()) bus.publish(normalized);
    }

    /**
     * Opens a stream. Calls {@link LiveSink#ready(int)} first, then delivers catch-up and live
     * invalidations until the returned subscription is closed.
     *
     * @param covered tokens the client is moving from a stream that stays ready until this one is;
     *     only what that stream may not have delivered yet is caught up
     * @param fresh tokens no stream has covered yet; these are caught up
     * @throws IllegalArgumentException when there are no tokens or a limit is exceeded
     */
    public Subscription open(List<String> covered, List<String> fresh, String subject, LiveSink sink) {
        ensureOpen();
        Objects.requireNonNull(sink, "sink");
        int count = covered.size() + fresh.size();
        if (count == 0) throw new IllegalArgumentException("At least one token is required");
        if (count > maxTokensPerStream)
            throw new IllegalArgumentException("At most " + maxTokensPerStream + " tokens are allowed per stream");

        var now = clock.instant();
        var tags = new HashSet<String>();
        var stale = new HashSet<String>();
        var catchUp = new HashMap<Set<String>, Instant>();
        var coveredTags = new HashSet<String>();
        int rejected = 0;
        for (int index = 0; index < count; index++) {
            boolean isFresh = index >= covered.size();
            String token = isFresh ? fresh.get(index - covered.size()) : covered.get(index);
            var verified = tokens.verify(token, subject, now);
            if (verified.isEmpty()) {
                rejected++;
                claimedTags(token).forEach(stale::add);
                continue;
            }
            tags.addAll(verified.get().tags());
            if (isFresh) catchUp.merge(verified.get().tags(), verified.get().readAt().minus(clockSkew), (a, b) -> a.isBefore(b) ? a : b);
            else coveredTags.addAll(verified.get().tags());
        }
        if (tags.size() > maxTagsPerStream)
            throw new IllegalArgumentException("At most " + maxTagsPerStream + " tags are allowed per stream");

        sink.ready(rejected);
        var stream = new Stream(Set.copyOf(tags), sink);
        // Added inside compute: a closing stream removes the tag's set atomically once it is empty.
        for (var tag : stream.tags) {
            streamsByTag.compute(tag, (ignored, existing) -> {
                Set<Stream> streams = existing == null ? ConcurrentHashMap.newKeySet() : existing;
                streams.add(stream);
                return streams;
            });
        }

        // Registered before catch-up: every invalidation is caught up, delivered live, or both.
        // The client closes the old stream once this one is ready, along with any invalidation still
        // waiting there to be coalesced or written, so the last moments are caught up here.
        if (!coveredTags.isEmpty()) catchUp.merge(coveredTags, now.minus(handoverWindow), (a, b) -> a.isBefore(b) ? a : b);
        for (var entry : catchUp.entrySet()) {
            recent.invalidatedSince(entry.getKey(), entry.getValue(), clock.instant())
                .ifPresentOrElse(stale::addAll, () -> stale.addAll(entry.getKey()));
        }
        if (!stale.isEmpty()) stream.deliver(Set.copyOf(stale));
        return stream::close;
    }

    /** The number of streams open on this node. */
    public int streamCount() {
        var streams = new HashSet<Stream>();
        streamsByTag.values().forEach(streams::addAll);
        return streams.size();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            busSubscription.close();
            gapSubscription.close();
            streamsByTag.clear();
        }
    }

    private void received(Set<String> tags) {
        recent.record(tags, clock.instant());
        var targets = new HashMap<Stream, Set<String>>();
        for (var tag : tags) {
            var streams = streamsByTag.get(tag);
            if (streams == null) continue;
            for (var stream : streams) targets.computeIfAbsent(stream, ignored -> new HashSet<>()).add(tag);
        }
        targets.forEach((stream, matched) -> stream.deliver(Set.copyOf(matched)));
    }

    /**
     * The bus may have lost invalidations. Forget the catch-up history first, so a stream registering
     * concurrently is either found below or caught up against the new horizon; then tell every open
     * stream that all of its tags are stale.
     */
    private void gap() {
        if (closed.get()) return;
        recent.reset(clock.instant());
        var streams = new HashSet<Stream>();
        streamsByTag.values().forEach(streams::addAll);
        LOG.info("Live bus reported a gap; invalidating every tag of {} open stream(s)", streams.size());
        streams.forEach(stream -> stream.deliver(stream.tags));
    }

    /**
     * The tags an invalid token claims, so the client refetches the queries holding it. Echoing a
     * claim back reveals nothing: no real invalidation is sent for it.
     */
    private static Set<String> claimedTags(String token) {
        try {
            int dot = token == null || token.length() > TagTokens.MAX_TOKEN_LENGTH ? -1 : token.indexOf('.');
            if (dot < 1) return Set.of();
            var payload = new String(java.util.Base64.getUrlDecoder().decode(token.substring(0, dot)),
                java.nio.charset.StandardCharsets.UTF_8).split("\\|", -1);
            if (payload.length != 4) return Set.of();
            var claimed = new HashSet<String>();
            for (var tag : payload[3].split(" ")) if (Tags.isValid(tag)) claimed.add(tag);
            return claimed;
        } catch (IllegalArgumentException malformed) {
            return Set.of();
        }
    }

    private void ensureOpen() {
        if (closed.get()) throw new IllegalStateException("LiveHub is closed");
    }

    private final class Stream {
        private final Set<String> tags;
        private final LiveSink sink;
        private final AtomicBoolean open = new AtomicBoolean(true);

        private Stream(Set<String> tags, LiveSink sink) {
            this.tags = tags;
            this.sink = sink;
        }

        private void deliver(Set<String> matched) {
            if (!open.get()) return;
            try {
                sink.invalidate(matched);
            } catch (RuntimeException failure) {
                LOG.warn("Closing live stream after its sink failed", failure);
                close();
            }
        }

        private void close() {
            if (!open.compareAndSet(true, false)) return;
            for (var tag : tags) {
                streamsByTag.computeIfPresent(tag, (ignored, streams) -> {
                    streams.remove(this);
                    return streams.isEmpty() ? null : streams;
                });
            }
        }
    }

    /** Configures a {@link LiveHub}. Defaults follow protocol v2. */
    public static final class Builder {
        private final LiveBus bus;
        private final byte[] secret;
        private Clock clock = Clock.systemUTC();
        private Duration tokenTtl = Duration.ofHours(12);
        private Duration catchUpWindow = Duration.ofSeconds(60);
        private Duration clockSkew = Duration.ofSeconds(2);
        private Duration handoverWindow = Duration.ofSeconds(2);
        private int maxTokensPerStream = 256;
        private int maxTagsPerToken = 64;
        private int maxTagsPerStream = 1024;
        private int maxRememberedTags = 100_000;

        private Builder(LiveBus bus, byte[] secret) {
            this.bus = Objects.requireNonNull(bus, "bus");
            this.secret = Objects.requireNonNull(secret, "secret").clone();
        }

        public Builder clock(Clock value) { clock = Objects.requireNonNull(value, "clock"); return this; }
        public Builder tokenTtl(Duration value) { tokenTtl = positive(value, "tokenTtl"); return this; }
        public Builder catchUpWindow(Duration value) { catchUpWindow = positive(value, "catchUpWindow"); return this; }
        public Builder clockSkew(Duration value) {
            if (value == null || value.isNegative()) throw new IllegalArgumentException("clockSkew must not be negative");
            clockSkew = value;
            return this;
        }
        /**
         * How far back covered tokens are caught up: longer than a {@link LiveSink} takes to get an
         * invalidation to the client.
         */
        public Builder handoverWindow(Duration value) { handoverWindow = positive(value, "handoverWindow"); return this; }
        public Builder maxTokensPerStream(int value) { maxTokensPerStream = positive(value, "maxTokensPerStream"); return this; }
        public Builder maxTagsPerToken(int value) { maxTagsPerToken = positive(value, "maxTagsPerToken"); return this; }
        public Builder maxTagsPerStream(int value) { maxTagsPerStream = positive(value, "maxTagsPerStream"); return this; }
        public Builder maxRememberedTags(int value) { maxRememberedTags = positive(value, "maxRememberedTags"); return this; }

        public LiveHub build() { return new LiveHub(this); }

        private static Duration positive(Duration value, String name) {
            if (value == null || value.isNegative() || value.isZero()) throw new IllegalArgumentException(name + " must be positive");
            return value;
        }
        private static int positive(int value, String name) {
            if (value < 1) throw new IllegalArgumentException(name + " must be positive");
            return value;
        }
    }
}
