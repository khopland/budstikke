package io.github.khopland.budstikke.redis;

import io.github.khopland.budstikke.InMemoryBus;
import io.github.khopland.budstikke.LiveBus;
import io.github.khopland.budstikke.Subscription;
import io.github.khopland.budstikke.Tags;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.SubscriptionListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Broadcasts invalidated tags to every node over one Redis Pub/Sub channel. Local delivery never
 * depends on Redis; messages a node published itself are ignored when they come back.
 *
 * <p>Pub/Sub is not durable, so two things are done after a Redis failure. Tags this node failed to
 * send are kept (up to {@value #MAX_UNSENT_TAGS}) and sent once a publish succeeds again; past that
 * limit, a gap message tells every node to treat all of its tags as stale. And every time the channel
 * is (re)subscribed, this node reports a {@linkplain #subscribeGaps gap} for what it may have missed
 * while it was not subscribed.
 */
public final class RedisLiveBus implements LiveBus, MessageListener, SubscriptionListener, AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(RedisLiveBus.class);
    private static final AtomicLong NEXT_WARNING = new AtomicLong();
    /** The most tags kept for resending after failed publishes. */
    static final int MAX_UNSENT_TAGS = 1024;
    private static final int RESEND_BATCH = 64;

    /** The connection state, for health checks. */
    public enum State { CONNECTING, UP, DEGRADED, CLOSED }

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final String channel;
    private final int maxMessageBytes;
    private final String nodeId = UUID.randomUUID().toString();
    private final InMemoryBus local = new InMemoryBus();
    private final RedisMessageListenerContainer listener;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final RedisBridgeMetrics metrics;
    private final CopyOnWriteArrayList<Runnable> gapListeners = new CopyOnWriteArrayList<>();
    private final Object unsentLock = new Object();
    private final LinkedHashSet<String> unsent = new LinkedHashSet<>();
    private boolean unsentOverflowed;
    private volatile State state = State.CONNECTING;

    public RedisLiveBus(StringRedisTemplate redis, ObjectMapper json, String channel) {
        this(redis, json, channel, 65_536, RedisBridgeMetrics.NONE);
    }

    RedisLiveBus(StringRedisTemplate redis, ObjectMapper json, String channel, int maxMessageBytes, RedisBridgeMetrics metrics) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.json = Objects.requireNonNull(json, "json");
        this.channel = Objects.requireNonNull(channel, "channel");
        if (channel.isBlank()) throw new IllegalArgumentException("channel must not be blank");
        if (maxMessageBytes < 1) throw new IllegalArgumentException("maxMessageBytes must be positive");
        this.maxMessageBytes = maxMessageBytes;
        this.metrics = metrics;
        this.listener = new RedisMessageListenerContainer();
        this.listener.setConnectionFactory(Objects.requireNonNull(redis.getConnectionFactory(), "Redis connection factory"));
        this.listener.setErrorHandler(this::failed);
        this.listener.addMessageListener(this, new ChannelTopic(channel));
        this.listener.afterPropertiesSet();
        try {
            this.listener.start();
        } catch (RuntimeException failure) {
            failed(failure); // The container keeps retrying its subscription.
        }
    }

    public State state() { return state; }

    @Override
    public void publish(Set<String> tags) {
        ensureOpen();
        if (tags.isEmpty()) return;
        local.publish(tags);
        // Best effort: local delivery already happened. What failed to reach Redis is sent later.
        if (send(new Envelope(nodeId, List.copyOf(tags), false))) resendUnsent();
        else remember(tags);
    }

    @Override
    public Subscription subscribeGaps(Runnable listener) {
        ensureOpen();
        gapListeners.add(listener);
        return () -> gapListeners.remove(listener);
    }

    @Override
    public Subscription subscribe(Consumer<Set<String>> listener) {
        ensureOpen();
        return local.subscribe(listener);
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            byte[] body = Objects.requireNonNull(message.getBody(), "Redis message body");
            if (body.length > maxMessageBytes) throw new IllegalArgumentException("Redis message exceeds configured size limit");
            var envelope = json.readValue(body, Envelope.class);
            if (envelope.source() == null || envelope.source().isBlank())
                throw new IllegalArgumentException("Redis message source must not be blank");
            if (envelope.gap()) {
                setState(State.UP);
                if (!nodeId.equals(envelope.source())) reportGap("node " + envelope.source() + " lost invalidations");
                return;
            }
            if (envelope.tags() == null || envelope.tags().isEmpty() || !envelope.tags().stream().allMatch(Tags::isValid))
                throw new IllegalArgumentException("Redis message tags are invalid");
            setState(State.UP);
            if (!nodeId.equals(envelope.source())) {
                local.publish(Set.copyOf(envelope.tags()));
                metrics.delivered();
            }
            resendUnsent();
        } catch (RuntimeException failure) {
            failed(failure);
        }
    }

    /**
     * Called on the first subscription and again after every reconnect. Messages published while this
     * node was not subscribed are gone, so report a gap; on the first subscription it only moves the
     * catch-up horizon to now.
     */
    @Override public void onChannelSubscribed(byte[] channel, long count) {
        setState(State.UP);
        reportGap("subscribed to Redis channel");
        resendUnsent();
    }

    @Override public void onChannelUnsubscribed(byte[] channel, long count) {
        if (!closed.get()) failed(new IllegalStateException("Redis Pub/Sub channel unsubscribed"));
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            listener.stop();
            try { listener.destroy(); } catch (Exception ignored) { }
            setState(State.CLOSED);
        }
    }

    private void setState(State value) { state = value; metrics.state(value); }

    private boolean send(Envelope envelope) {
        try {
            redis.convertAndSend(channel, json.writeValueAsString(envelope));
            metrics.published();
            return true;
        } catch (Exception failure) {
            failed(failure);
            return false;
        }
    }

    private void remember(Collection<String> tags) {
        synchronized (unsentLock) {
            for (var tag : tags) {
                if (unsent.size() >= MAX_UNSENT_TAGS && !unsent.contains(tag)) {
                    unsentOverflowed = true;
                    unsent.clear(); // Every node will be told to treat everything as stale instead.
                    return;
                }
                if (!unsentOverflowed) unsent.add(tag);
            }
        }
    }

    private void resendUnsent() {
        List<String> tags;
        boolean overflowed;
        synchronized (unsentLock) {
            if (unsent.isEmpty() && !unsentOverflowed) return;
            tags = new ArrayList<>(unsent);
            overflowed = unsentOverflowed;
            unsent.clear();
            unsentOverflowed = false;
        }
        if (overflowed) {
            if (!send(new Envelope(nodeId, List.of(), true))) synchronized (unsentLock) { unsentOverflowed = true; }
            return;
        }
        for (int from = 0; from < tags.size(); from += RESEND_BATCH) {
            var batch = tags.subList(from, Math.min(tags.size(), from + RESEND_BATCH));
            if (!send(new Envelope(nodeId, List.copyOf(batch), false))) {
                remember(tags.subList(from, tags.size()));
                return;
            }
        }
    }

    private void reportGap(String reason) {
        if (closed.get()) return;
        metrics.gap();
        LOG.debug("Reporting a live bus gap: {}", reason);
        for (var listener : gapListeners) {
            try {
                listener.run();
            } catch (RuntimeException failure) {
                LOG.warn("Live bus gap listener failed", failure);
            }
        }
    }

    private void failed(Throwable failure) {
        setState(State.DEGRADED);
        metrics.failure();
        long now = System.nanoTime(), next = NEXT_WARNING.get();
        if (now >= next && NEXT_WARNING.compareAndSet(next, now + TimeUnit.MINUTES.toNanos(1)))
            LOG.warn("Redis Pub/Sub is degraded: {}", failure.getMessage());
    }

    private void ensureOpen() {
        if (closed.get()) throw new IllegalStateException("Redis live bus is closed");
    }

    /** {@code gap} asks every other node to treat all of its tags as stale; {@code tags} is then empty. */
    record Envelope(String source, List<String> tags, boolean gap) { }
}
