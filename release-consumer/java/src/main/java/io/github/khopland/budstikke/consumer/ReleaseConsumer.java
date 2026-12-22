package io.github.khopland.budstikke.consumer;

import io.github.khopland.budstikke.InMemoryBus;
import io.github.khopland.budstikke.LiveBus;
import io.github.khopland.budstikke.LiveHub;
import io.github.khopland.budstikke.LiveSink;
import io.github.khopland.budstikke.Tags;
import io.github.khopland.budstikke.mvc.Live;
import io.github.khopland.budstikke.mvc.LiveSubjectResolver;
import io.github.khopland.budstikke.mvc.BudstikkeProperties;
import io.github.khopland.budstikke.postgres.PostgresBudstikkeProperties;
import io.github.khopland.budstikke.postgres.PostgresLiveBus;
import io.github.khopland.budstikke.redis.RedisLiveBus;
import io.github.khopland.budstikke.redis.RedisBudstikkeProperties;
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

        var bridge = new BudstikkeProperties();
        bridge.setMaxConnections(10);
        var redis = new RedisBudstikkeProperties();
        redis.setMaxMessageBytes(4_096);
        RedisLiveBus.State.valueOf("UP");
        var postgres = new PostgresBudstikkeProperties();
        postgres.setChannel("consumer_invalidations");
        PostgresLiveBus.State.valueOf("UP");
    }
}
