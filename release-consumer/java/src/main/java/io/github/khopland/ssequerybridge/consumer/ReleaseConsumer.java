package io.github.khopland.ssequerybridge.consumer;

import io.github.khopland.ssequerybridge.InMemoryBus;
import io.github.khopland.ssequerybridge.LiveBus;
import io.github.khopland.ssequerybridge.LiveHub;
import io.github.khopland.ssequerybridge.LiveSink;
import io.github.khopland.ssequerybridge.Tags;
import io.github.khopland.ssequerybridge.mvc.Live;
import io.github.khopland.ssequerybridge.mvc.LiveSubjectResolver;
import io.github.khopland.ssequerybridge.mvc.SseQueryBridgeProperties;
import io.github.khopland.ssequerybridge.redis.RedisLiveBus;
import io.github.khopland.ssequerybridge.redis.RedisSseQueryBridgeProperties;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Compiles against the public API exposed by a staged release candidate. */
final class ReleaseConsumer {
    private ReleaseConsumer() {}

    static void usePublicApi() {
        LiveBus bus = new InMemoryBus();
        var secret = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        try (var hub = LiveHub.builder(bus, secret).build()) {
            var token = hub.token(Set.of(Tags.require("todos")), "", Instant.now());
            try (var subscription = hub.open(List.of(token), List.of(), "", new LiveSink() {
                @Override public void ready(int rejected) {}
                @Override public void invalidate(Set<String> tags) {}
            })) {
                new Live(hub, LiveSubjectResolver.principalName(), Clock.systemUTC()).invalidate("todos");
            }
        }

        var bridge = new SseQueryBridgeProperties();
        bridge.setMaxConnections(10);
        var redis = new RedisSseQueryBridgeProperties();
        redis.setMaxMessageBytes(4_096);
        RedisLiveBus.State.valueOf("UP");
    }
}
