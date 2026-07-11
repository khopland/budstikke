package com.github.khopland.ssequerybridge.redis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.github.khopland.ssequerybridge.QueryKey;
import com.github.khopland.ssequerybridge.UpdateEvent;
import com.github.khopland.ssequerybridge.UpdateEventPublisher;
import com.github.khopland.ssequerybridge.UpdateEventSubscriber;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.StreamOperations;

/**
 * Redis Streams implementation that gives every application instance its own
 * independent stream tail. It deliberately does not use a consumer group:
 * groups load-balance records while live-update instances need broadcast.
 */
public final class RedisStreamUpdateTransport
        implements UpdateEventPublisher, UpdateEventSubscriber, AutoCloseable {

    private static final TypeReference<List<QueryKey>> QUERY_KEYS = new TypeReference<>() { };

    private final StreamOperations<String, String, String> streams;
    private final ObjectMapper objectMapper;
    private final RedisStreamSettings settings;
    private final CopyOnWriteArrayList<RedisSubscription> subscriptions = new CopyOnWriteArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean tailStarted = new AtomicBoolean();
    private volatile Thread tailThread;
    private volatile String tailOffset;

    public RedisStreamUpdateTransport(
            StringRedisTemplate redis, ObjectMapper objectMapper, RedisStreamSettings settings) {
        Objects.requireNonNull(redis, "redis");
        this.streams = redis.opsForStream();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public void publish(UpdateEvent event) {
        Objects.requireNonNull(event, "event");
        ensureOpen();

        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("topic", event.topic());
        fields.put("queryKeys", writeJson(event.queryKeys()));
        fields.put("occurredAt", event.occurredAt().toString());

        RecordId id = streams.add(
                StreamRecords.newRecord().in(settings.key()).ofMap(fields));
        if (id == null) {
            throw new IllegalStateException("Redis did not return an ID for the appended update");
        }
        streams.trim(settings.key(), settings.maxLength(), true);
    }

    @Override
    public synchronized Subscription subscribe(Set<String> topics, Consumer<UpdateEvent> consumer) {
        Objects.requireNonNull(topics, "topics");
        Objects.requireNonNull(consumer, "consumer");
        ensureOpen();

        if (tailStarted.compareAndSet(false, true)) {
            // Capture the offset before making the first subscription visible, avoiding
            // a gap between registration and the first blocking read.
            tailOffset = currentTailId();
        }
        RedisSubscription subscription = new RedisSubscription(Set.copyOf(topics), consumer);
        subscriptions.add(subscription);
        startTailIfNeeded();
        return subscription;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            List.copyOf(subscriptions).forEach(RedisSubscription::close);
            Thread running = tailThread;
            if (running != null) {
                running.interrupt();
            }
        }
    }

    private void ensureOpen() {
        if (closed.get()) {
            throw new IllegalStateException("Redis update transport is closed");
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Could not serialize update event", exception);
        }
    }

    private UpdateEvent decode(MapRecord<String, String, String> record) {
        Map<String, String> fields = record.getValue();
        try {
            return new UpdateEvent(
                    record.getId().getValue(),
                    required(fields, "topic"),
                    objectMapper.readValue(required(fields, "queryKeys"), QUERY_KEYS),
                    Instant.parse(required(fields, "occurredAt")));
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Invalid update record " + record.getId(), exception);
        }
    }

    private static String required(Map<String, String> fields, String name) {
        String value = fields.get(name);
        if (value == null) {
            throw new IllegalArgumentException("Missing Redis Stream field: " + name);
        }
        return value;
    }

    private String currentTailId() {
        List<MapRecord<String, String, String>> records = streams
                .reverseRange(settings.key(), Range.unbounded(), Limit.limit().count(1));
        return records == null || records.isEmpty() ? "0-0" : records.getFirst().getId().getValue();
    }

    private synchronized void startTailIfNeeded() {
        if (tailThread == null) {
            tailThread = Thread.ofVirtual().name("sse-query-bridge-redis-tail").start(this::tail);
        }
    }

    private void tail() {
        while (!closed.get()) {
            try {
                List<MapRecord<String, String, String>> records = streams.read(
                        StreamReadOptions.empty()
                                .count(settings.batchSize())
                                .block(settings.pollTimeout()),
                        StreamOffset.create(settings.key(), ReadOffset.from(tailOffset)));
                if (records == null) {
                    continue;
                }
                for (MapRecord<String, String, String> record : records) {
                    tailOffset = record.getId().getValue();
                    UpdateEvent event = decode(record);
                    for (RedisSubscription subscription : subscriptions) {
                        subscription.dispatch(event);
                    }
                }
            } catch (RuntimeException exception) {
                if (closed.get() || Thread.currentThread().isInterrupted()) {
                    return;
                }
                try {
                    Thread.sleep(settings.pollTimeout());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private final class RedisSubscription implements Subscription {
        private final Set<String> topics;
        private final Consumer<UpdateEvent> consumer;
        private final AtomicBoolean active = new AtomicBoolean(true);

        private RedisSubscription(Set<String> topics, Consumer<UpdateEvent> consumer) {
            this.topics = topics;
            this.consumer = consumer;
        }

        private void dispatch(UpdateEvent event) {
            if (active.get() && (topics.isEmpty() || topics.contains(event.topic()))) {
                try {
                    consumer.accept(event);
                } catch (RuntimeException ignored) {
                    // One browser/local subscriber must not stop fan-out to the others.
                }
            }
        }

        @Override
        public void close() {
            if (active.compareAndSet(true, false)) {
                subscriptions.remove(this);
            }
        }
    }
}
