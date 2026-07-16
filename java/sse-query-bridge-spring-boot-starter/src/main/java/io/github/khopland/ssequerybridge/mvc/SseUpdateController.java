package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import io.github.khopland.ssequerybridge.Subscription;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

@RestController
public final class SseUpdateController {
    private static final Logger LOG = LoggerFactory.getLogger(SseUpdateController.class);
    private static final AtomicLong NEXT_WARNING = new AtomicLong();
    private static final Pattern TOPIC = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    private final InvalidationSubscriber subscriber;
    private final SseQueryBridgeProperties properties;
    private final TopicAccessPolicy topicAccessPolicy;
    private final BridgeMetrics metrics;
    private final ObjectMapper objectMapper;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        var thread = new Thread(r, "sse-query-bridge-heartbeats"); thread.setDaemon(true); return thread;
    });
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();

    public SseUpdateController(InvalidationSubscriber subscriber, SseQueryBridgeProperties properties,
                               TopicAccessPolicy topicAccessPolicy) {
        this(subscriber, properties, topicAccessPolicy, BridgeMetrics.NONE, new ObjectMapper());
    }

    SseUpdateController(InvalidationSubscriber subscriber, SseQueryBridgeProperties properties,
                        TopicAccessPolicy topicAccessPolicy, BridgeMetrics metrics, ObjectMapper objectMapper) {
        this.subscriber = subscriber;
        this.properties = properties;
        this.topicAccessPolicy = topicAccessPolicy;
        this.metrics = metrics;
        this.objectMapper = objectMapper;
    }

    @GetMapping(path = "${sse-query-bridge.endpoint:/sse-query-bridge/events}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> events(@RequestParam(name = "topics", defaultValue = "") String topics,
                                              HttpServletRequest request, Principal principal) {
        if (requestTargetBytes(request) > properties.getMaxRequestTargetBytes())
            throw badRequest("Request target exceeds " + properties.getMaxRequestTargetBytes() + " bytes");
        var exactTopics = parseTopics(topics, properties.getMaxTopicsPerConnection());
        if (!topicAccessPolicy.canSubscribe(principal, exactTopics)) {
            metrics.authorizationDenied();
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Topic subscription is not allowed");
        }
        var connection = new Connection(new SseEmitter(properties.getConnectionTimeout().toMillis()));
        synchronized (connections) {
            if (connections.size() >= properties.getMaxConnections())
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Too many active SSE connections");
            connections.add(connection);
        }
        metrics.opened();
        try {
            connection.start(exactTopics);
        } catch (RuntimeException | Error failure) {
            connection.close();
            throw failure;
        }
        return ResponseEntity.ok()
            .cacheControl(org.springframework.http.CacheControl.noStore())
            .header("X-Accel-Buffering", "no")
            .header(HttpHeaders.CONNECTION, "keep-alive")
            .body(connection.emitter);
    }

    static Set<String> parseTopics(String value, int maximum) {
        if (value == null || value.isBlank()) throw badRequest("At least one topic is required");
        var parts = Arrays.stream(value.split(",", -1)).map(String::trim).toList();
        if (parts.stream().anyMatch(topic -> !TOPIC.matcher(topic).matches())) throw badRequest("Invalid topic");
        var parsed = parts.stream().collect(Collectors.toUnmodifiableSet());
        if (parsed.size() > maximum) throw badRequest("At most " + maximum + " topics can be subscribed to per connection");
        return parsed;
    }

    @PreDestroy public void shutdown() {
        connections.forEach(Connection::close);
        scheduler.shutdownNow();
    }

    int connectionCount() { return connections.size(); }
    private static ResponseStatusException badRequest(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static int requestTargetBytes(HttpServletRequest request) {
        var query = request.getQueryString();
        return (request.getRequestURI() + (query == null ? "" : "?" + query)).getBytes(StandardCharsets.UTF_8).length;
    }

    private final class Connection {
        private final SseEmitter emitter;
        private final ArrayBlockingQueue<SseEmitter.SseEventBuilder> queue = new ArrayBlockingQueue<>(properties.getQueueCapacity());
        private final AtomicBoolean closed = new AtomicBoolean();
        private Subscription subscription = () -> {};
        private ScheduledFuture<?> heartbeat;
        private Thread worker;

        private Connection(SseEmitter emitter) { this.emitter = emitter; }

        private void start(Set<String> topics) {
            emitter.onCompletion(this::close);
            emitter.onTimeout(() -> { close(); emitter.complete(); });
            emitter.onError(ignored -> close());
            enqueue(SseEmitter.event().name("ready").data(new ReadyEvent(InvalidationEvent.VERSION)));
            metrics.ready();
            metrics.resync();
            subscription = subscriber.subscribe(topics, this::invalidate);
            heartbeat = scheduler.scheduleAtFixedRate(
                () -> enqueue(SseEmitter.event().comment("heartbeat")),
                properties.getHeartbeatInterval().toMillis(), properties.getHeartbeatInterval().toMillis(), TimeUnit.MILLISECONDS);
            worker = Thread.ofVirtual().name("sse-query-bridge-delivery").start(this::deliver);
        }

        private void invalidate(InvalidationEvent event) {
            try {
                var wire = new WireEvent(event.version(), event.id(), event.topic(), event.occurredAt().toString());
                byte[] data = objectMapper.writeValueAsBytes(wire);
                if (data.length > properties.getMaxEventBytes()) { fail(new IOException("Event exceeds configured size limit")); return; }
                enqueue(SseEmitter.event().id(event.id()).name("invalidate").data(new String(data, StandardCharsets.UTF_8)));
            } catch (RuntimeException failure) {
                fail(failure);
            }
        }

        private void enqueue(SseEmitter.SseEventBuilder event) {
            if (!closed.get() && !queue.offer(event)) fail(new IOException("SSE client queue overflow"));
        }

        private void deliver() {
            try {
                while (!closed.get()) { emitter.send(queue.take()); metrics.delivered(); }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (IOException | IllegalStateException failure) {
                fail(failure);
            }
        }

        private void fail(Throwable failure) {
            metrics.dropped();
            long now = System.nanoTime(), next = NEXT_WARNING.get();
            if (now >= next && NEXT_WARNING.compareAndSet(next, now + TimeUnit.MINUTES.toNanos(1)))
                LOG.warn("Closing SSE connection after delivery failure: {}", failure.getMessage());
            close();
            try { emitter.completeWithError(failure); } catch (IllegalStateException ignored) {}
        }

        private void close() {
            if (!closed.compareAndSet(false, true)) return;
            subscription.close();
            if (heartbeat != null) heartbeat.cancel(false);
            if (worker != null) worker.interrupt();
            queue.clear();
            synchronized (connections) { connections.remove(this); }
            metrics.closed();
        }
    }

    private record ReadyEvent(int version) {}
    private record WireEvent(int version, String id, String topic, String occurredAt) { }
}
