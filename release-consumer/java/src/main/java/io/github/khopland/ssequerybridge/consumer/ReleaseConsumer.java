package io.github.khopland.ssequerybridge.consumer;

import io.github.khopland.ssequerybridge.ExactTopicFanout;
import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.mvc.SseQueryBridgeProperties;
import io.github.khopland.ssequerybridge.mvc.TopicAccessPolicy;
import io.github.khopland.ssequerybridge.mvc.UpdateNotifier;
import io.github.khopland.ssequerybridge.redis.RedisPubSubTransport;
import io.github.khopland.ssequerybridge.redis.RedisSseQueryBridgeProperties;
import java.time.Clock;
import java.util.Set;

/** Compiles against the public API exposed by a staged release candidate. */
final class ReleaseConsumer {
    private ReleaseConsumer() {}

    static void usePublicApi() {
        try (var fanout = new ExactTopicFanout(failure -> {})) {
            try (var subscription = fanout.subscribe(Set.of("todos"), ReleaseConsumer::receive)) {
                new UpdateNotifier(fanout, Clock.systemUTC()).invalidate("todos");
            }
        }

        var bridge = new SseQueryBridgeProperties();
        bridge.setMaxConnections(10);
        var redis = new RedisSseQueryBridgeProperties();
        redis.setMaxMessageBytes(4_096);
        TopicAccessPolicy policy = (principal, topics) -> true;
        if (!policy.canSubscribe(null, Set.of("todos"))) throw new AssertionError();
        RedisPubSubTransport.State.valueOf("UP");
    }

    private static void receive(InvalidationEvent event) {
        event.topic();
    }
}
