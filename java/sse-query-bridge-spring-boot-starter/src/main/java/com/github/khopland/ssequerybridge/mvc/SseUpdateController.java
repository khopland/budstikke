package com.github.khopland.ssequerybridge.mvc;

import com.github.khopland.ssequerybridge.UpdateEventSubscriber;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
public final class SseUpdateController {
    private final UpdateEventSubscriber subscriber;
    private final SseQueryBridgeProperties properties;

    public SseUpdateController(UpdateEventSubscriber subscriber, SseQueryBridgeProperties properties) {
        this.subscriber = subscriber;
        this.properties = properties;
    }

    @GetMapping(path = "${sse-query-bridge.endpoint:/sse-query-bridge/events}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestParam(name = "topics", defaultValue = "") String topics) {
        var emitter = new SseEmitter(properties.getConnectionTimeout().toMillis());
        var subscription = subscriber.subscribe(parseTopics(topics, properties.getMaxTopicsPerConnection()), event -> {
            try {
                emitter.send(SseEmitter.event().id(event.id()).name("invalidate").data(WireEvent.from(event)));
            } catch (IOException | IllegalStateException failure) {
                emitter.completeWithError(failure);
            }
        });
        emitter.onCompletion(subscription::close);
        emitter.onTimeout(() -> { subscription.close(); emitter.complete(); });
        emitter.onError(ignored -> subscription.close());
        try {
            emitter.send(SseEmitter.event().name("ready").comment("connected"));
        } catch (IOException failure) {
            subscription.close();
            emitter.completeWithError(failure);
        }
        return emitter;
    }

    static Set<String> parseTopics(String value, int maximum) {
        if (value == null || value.isBlank()) return Set.of();
        var parts = Arrays.stream(value.split(",", -1)).map(String::trim).toList();
        if (parts.stream().anyMatch(String::isEmpty)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "topics cannot contain blank names");
        }
        var parsed = parts.stream()
            .collect(Collectors.toUnmodifiableSet());
        if (parsed.size() > maximum) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "At most " + maximum + " topics can be subscribed to per connection");
        }
        return parsed;
    }

    /** Keeps the transport JSON stable without coupling the core model to Jackson. */
    private record WireEvent(String id, String topic, List<List<Object>> queryKeys, Instant occurredAt) {
        private static WireEvent from(com.github.khopland.ssequerybridge.UpdateEvent event) {
            return new WireEvent(event.id(), event.topic(),
                event.queryKeys().stream().map(key -> key.segments()).toList(), event.occurredAt());
        }
    }
}
