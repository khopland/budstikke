package io.github.khopland.ssequerybridge.redis;

import io.github.khopland.ssequerybridge.ExactTopicFanout;
import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.InvalidationPublisher;
import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import io.github.khopland.ssequerybridge.Subscription;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.SubscriptionListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/** Best-effort cross-instance invalidation over one Redis Pub/Sub channel. */
public final class RedisPubSubTransport
        implements InvalidationPublisher, InvalidationSubscriber, MessageListener, SubscriptionListener, AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(RedisPubSubTransport.class);
    private static final AtomicLong NEXT_WARNING = new AtomicLong();
    private static final AtomicLong NEXT_SUBSCRIBER_WARNING = new AtomicLong();

    public enum State { CONNECTING, UP, DEGRADED, CLOSED }

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final String channel;
    private final int maxMessageBytes;
    private final String instanceId = UUID.randomUUID().toString();
    private final RedisMessageListenerContainer listener;
    private final ExactTopicFanout fanout;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final RedisBridgeMetrics metrics;
    private volatile State state = State.CONNECTING;

    public RedisPubSubTransport(StringRedisTemplate redis, ObjectMapper objectMapper, String channel) {
        this(redis, objectMapper, channel, 4_096, RedisBridgeMetrics.NONE);
    }

    RedisPubSubTransport(StringRedisTemplate redis, ObjectMapper objectMapper, String channel,
                         int maxMessageBytes, RedisBridgeMetrics metrics) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.channel = Objects.requireNonNull(channel, "channel");
        if (maxMessageBytes < 1) throw new IllegalArgumentException("maxMessageBytes must be positive");
        this.maxMessageBytes = maxMessageBytes;
        this.metrics = metrics;
        this.fanout = new ExactTopicFanout(this::subscriberFailed);
        if (channel.isBlank()) throw new IllegalArgumentException("channel must not be blank");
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
    public void publish(InvalidationEvent event) {
        Objects.requireNonNull(event, "event");
        ensureOpen();
        fanout.publish(event); // Local delivery never depends on Redis.
        try {
            redis.convertAndSend(channel, objectMapper.writeValueAsString(new Envelope(instanceId, event)));
            metrics.published();
        } catch (Exception failure) {
            failed(failure); // Pub/Sub is best effort; local delivery already happened.
        }
    }

    @Override
    public Subscription subscribe(Set<String> exactTopics, Consumer<InvalidationEvent> consumer) {
        Objects.requireNonNull(exactTopics, "exactTopics");
        Objects.requireNonNull(consumer, "consumer");
        ensureOpen();
        return fanout.subscribe(exactTopics, event -> {
            consumer.accept(event);
            metrics.delivered();
        });
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            byte[] body = Objects.requireNonNull(message.getBody(), "Redis message body");
            if (body.length > maxMessageBytes) throw new IllegalArgumentException("Redis message exceeds configured size limit");
            Envelope envelope = objectMapper.readValue(body, Envelope.class);
            if (envelope.source() == null || envelope.source().isBlank())
                throw new IllegalArgumentException("Redis message source must not be blank");
            Objects.requireNonNull(envelope.event(), "Redis message event");
            setState(State.UP);
            if (!instanceId.equals(envelope.source())) fanout.publish(envelope.event());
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
            fanout.close();
            setState(State.CLOSED);
        }
    }

    private void setState(State value) { state = value; metrics.state(value); }
    private void failed(Throwable failure) {
        setState(State.DEGRADED);
        metrics.failure();
        long now = System.nanoTime(), next = NEXT_WARNING.get();
        if (now >= next && NEXT_WARNING.compareAndSet(next, now + java.util.concurrent.TimeUnit.MINUTES.toNanos(1)))
            LOG.warn("Redis Pub/Sub is degraded: {}", failure.getMessage());
    }

    private void subscriberFailed(Throwable failure) {
        metrics.subscriberFailed();
        long now = System.nanoTime(), next = NEXT_SUBSCRIBER_WARNING.get();
        if (now >= next && NEXT_SUBSCRIBER_WARNING.compareAndSet(next, now + java.util.concurrent.TimeUnit.MINUTES.toNanos(1)))
            LOG.warn("Closing invalidation subscriber after callback failure: {}", failure.getMessage());
    }

    private void ensureOpen() {
        if (closed.get()) throw new IllegalStateException("Redis Pub/Sub transport is closed");
    }

    private record Envelope(String source, InvalidationEvent event) { }
}
