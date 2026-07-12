package io.github.khopland.ssequerybridge.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

@Testcontainers(disabledWithoutDocker = true)
class RedisPubSubTransportIntegrationTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8-alpine"))
            .withExposedPorts(6379);

    @Test
    void exchangesInvalidationsBetweenInstancesAndFiltersLocally() throws Exception {
        try (Fixture first = fixture(); Fixture second = fixture()) {
            LinkedBlockingQueue<InvalidationEvent> received = new LinkedBlockingQueue<>();
            second.transport.subscribe(Set.of("orders"), received::add);
            awaitUp(first.transport);
            awaitUp(second.transport);

            InvalidationEvent event = new InvalidationEvent(
                    1, "event-1", "orders", Instant.parse("2026-01-02T03:04:05Z"));
            first.transport.publish(event);

            assertThat(received.poll(5, TimeUnit.SECONDS)).isEqualTo(event);
        }
    }

    private static Fixture fixture() {
        LettuceConnectionFactory connection = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connection.afterPropertiesSet();
        StringRedisTemplate redis = new StringRedisTemplate(connection);
        redis.afterPropertiesSet();
        return new Fixture(connection, new RedisPubSubTransport(redis, new ObjectMapper(), "test-invalidations"));
    }

    private static void awaitUp(RedisPubSubTransport transport) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (transport.state() != RedisPubSubTransport.State.UP && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(transport.state()).isEqualTo(RedisPubSubTransport.State.UP);
    }

    private record Fixture(LettuceConnectionFactory connection, RedisPubSubTransport transport) implements AutoCloseable {
        @Override public void close() {
            transport.close();
            connection.destroy();
        }
    }
}
