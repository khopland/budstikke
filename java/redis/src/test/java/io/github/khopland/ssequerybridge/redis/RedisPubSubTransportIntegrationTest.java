package io.github.khopland.ssequerybridge.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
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

    @Test
    void keepsLocalDeliveryDuringOutageAndRecoversCrossInstanceDelivery() throws Exception {
        boolean paused = false;
        try (Fixture first = fixture(); Fixture second = fixture()) {
            LinkedBlockingQueue<InvalidationEvent> local = new LinkedBlockingQueue<>();
            LinkedBlockingQueue<InvalidationEvent> remote = new LinkedBlockingQueue<>();
            first.transport.subscribe(Set.of("orders"), local::add);
            second.transport.subscribe(Set.of("orders"), remote::add);
            awaitUp(first.transport);
            awaitUp(second.transport);

            REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
            paused = true;
            InvalidationEvent duringOutage = event("during-outage");
            first.transport.publish(duringOutage);

            assertThat(local.poll(1, TimeUnit.SECONDS)).isEqualTo(duringOutage);
            assertThat(remote.poll(200, TimeUnit.MILLISECONDS)).isNull();
            awaitState(first.transport, RedisPubSubTransport.State.DEGRADED);

            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
            paused = false;
            awaitRemoteDelivery(first.transport, remote);
        } finally {
            if (paused) REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }

    private static InvalidationEvent event(String id) {
        return new InvalidationEvent(1, id, "orders", Instant.parse("2026-01-02T03:04:05Z"));
    }

    private static Fixture fixture() {
        RedisStandaloneConfiguration server = new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379));
        LettuceClientConfiguration client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(1)).build();
        LettuceConnectionFactory connection = new LettuceConnectionFactory(server, client);
        connection.afterPropertiesSet();
        StringRedisTemplate redis = new StringRedisTemplate(connection);
        redis.afterPropertiesSet();
        return new Fixture(connection, new RedisPubSubTransport(redis, new ObjectMapper(), "test-invalidations"));
    }

    private static void awaitUp(RedisPubSubTransport transport) throws InterruptedException {
        awaitState(transport, RedisPubSubTransport.State.UP);
    }

    private static void awaitState(RedisPubSubTransport transport, RedisPubSubTransport.State state)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (transport.state() != state && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(transport.state()).isEqualTo(state);
    }

    private static void awaitRemoteDelivery(
            RedisPubSubTransport publisher, LinkedBlockingQueue<InvalidationEvent> remote)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        int attempt = 0;
        while (System.nanoTime() < deadline) {
            InvalidationEvent event = event("after-recovery-" + attempt++);
            publisher.publish(event);
            if (event.equals(remote.poll(250, TimeUnit.MILLISECONDS))) return;
        }
        throw new AssertionError("Cross-instance delivery did not recover");
    }

    private record Fixture(LettuceConnectionFactory connection, RedisPubSubTransport transport) implements AutoCloseable {
        @Override public void close() {
            transport.close();
            connection.destroy();
        }
    }
}
