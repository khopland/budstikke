package io.github.khopland.ssequerybridge.redis;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.InvalidationPublisher;
import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import io.github.khopland.ssequerybridge.Subscription;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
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

    public enum State { CONNECTING, UP, DEGRADED, CLOSED }

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final String channel;
    private final String instanceId = UUID.randomUUID().toString();
    private final RedisMessageListenerContainer listener;
    private final CopyOnWriteArrayList<LocalSubscription> subscriptions = new CopyOnWriteArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final RedisBridgeMetrics metrics;
    private volatile State state = State.CONNECTING;

    public RedisPubSubTransport(StringRedisTemplate redis, ObjectMapper objectMapper, String channel) {
        this(redis, objectMapper, channel, RedisBridgeMetrics.NONE);
    }

    RedisPubSubTransport(StringRedisTemplate redis, ObjectMapper objectMapper, String channel, RedisBridgeMetrics metrics) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.channel = Objects.requireNonNull(channel, "channel");
        this.metrics = metrics;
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
        dispatch(event); // Local delivery never depends on Redis.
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
        LocalSubscription subscription = new LocalSubscription(Set.copyOf(exactTopics), consumer);
        subscriptions.add(subscription);
        return subscription;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            Envelope envelope = objectMapper.readValue(message.getBody(), Envelope.class);
            setState(State.UP);
            if (!instanceId.equals(envelope.source())) dispatch(envelope.event());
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
            subscriptions.clear();
            listener.stop();
            try { listener.destroy(); } catch (Exception ignored) { }
            setState(State.CLOSED);
        }
    }

    private void dispatch(InvalidationEvent event) {
        for (LocalSubscription subscription : subscriptions) if (subscription.dispatch(event)) metrics.delivered();
    }

    private void setState(State value) { state = value; metrics.state(value); }
    private void failed(Throwable failure) {
        setState(State.DEGRADED);
        metrics.failure();
        long now = System.nanoTime(), next = NEXT_WARNING.get();
        if (now >= next && NEXT_WARNING.compareAndSet(next, now + java.util.concurrent.TimeUnit.MINUTES.toNanos(1)))
            LOG.warn("Redis Pub/Sub is degraded: {}", failure.getMessage());
    }

    private void ensureOpen() {
        if (closed.get()) throw new IllegalStateException("Redis Pub/Sub transport is closed");
    }

    private record Envelope(String source, InvalidationEvent event) { }

    private final class LocalSubscription implements Subscription {
        private final Set<String> topics;
        private final Consumer<InvalidationEvent> consumer;
        private final AtomicBoolean active = new AtomicBoolean(true);

        private LocalSubscription(Set<String> topics, Consumer<InvalidationEvent> consumer) {
            this.topics = topics;
            this.consumer = consumer;
        }

        private boolean dispatch(InvalidationEvent event) {
            if (active.get() && (topics.isEmpty() || topics.contains(event.topic()))) {
                try { consumer.accept(event); return true; } catch (RuntimeException failure) { failed(failure); }
            }
            return false;
        }

        @Override public void close() {
            if (active.compareAndSet(true, false)) subscriptions.remove(this);
        }
    }
}
