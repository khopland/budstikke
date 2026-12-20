package io.github.khopland.ssequerybridge.redis;

import io.github.khopland.ssequerybridge.InMemoryBus;
import io.github.khopland.ssequerybridge.LiveBus;
import io.github.khopland.ssequerybridge.Subscription;
import io.github.khopland.ssequerybridge.Tags;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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
 */
public final class RedisLiveBus implements LiveBus, MessageListener, SubscriptionListener, AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(RedisLiveBus.class);
    private static final AtomicLong NEXT_WARNING = new AtomicLong();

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
        try {
            redis.convertAndSend(channel, json.writeValueAsString(new Envelope(nodeId, List.copyOf(tags))));
            metrics.published();
        } catch (Exception failure) {
            failed(failure); // Best effort: local delivery already happened.
        }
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
            if (envelope.tags() == null || envelope.tags().isEmpty() || !envelope.tags().stream().allMatch(Tags::isValid))
                throw new IllegalArgumentException("Redis message tags are invalid");
            setState(State.UP);
            if (!nodeId.equals(envelope.source())) {
                local.publish(Set.copyOf(envelope.tags()));
                metrics.delivered();
            }
        } catch (RuntimeException failure) {
            failed(failure);
        }
    }

    @Override public void onChannelSubscribed(byte[] channel, long count) { setState(State.UP); }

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

    record Envelope(String source, List<String> tags) { }
}
