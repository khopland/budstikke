package io.github.khopland.budstikke.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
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
class RedisLiveBusIntegrationTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8-alpine"))
            .withExposedPorts(6379);

    @Test
    void exchangesInvalidationsBetweenInstancesAndFiltersLocally() throws Exception {
        try (Fixture first = fixture(); Fixture second = fixture()) {
            LinkedBlockingQueue<Set<String>> received = new LinkedBlockingQueue<>();
            second.transport.subscribe(received::add);
            awaitUp(first.transport);
            awaitUp(second.transport);

            first.transport.publish(Set.of("orders", "list:42"));

            assertThat(received.poll(5, TimeUnit.SECONDS)).isEqualTo(Set.of("orders", "list:42"));
            assertThat(received.poll(200, TimeUnit.MILLISECONDS)).as("delivered once").isNull();
        }
    }

    @Test
    void keepsLocalDeliveryDuringOutageAndRecoversCrossInstanceDelivery() throws Exception {
        boolean paused = false;
        try (Fixture first = fixture(); Fixture second = fixture()) {
            LinkedBlockingQueue<Set<String>> local = new LinkedBlockingQueue<>();
            LinkedBlockingQueue<Set<String>> remote = new LinkedBlockingQueue<>();
            first.transport.subscribe(local::add);
            second.transport.subscribe(remote::add);
            var everythingRemote = new java.util.concurrent.CopyOnWriteArrayList<Set<String>>();
            second.transport.subscribe(everythingRemote::add);
            awaitUp(first.transport);
            awaitUp(second.transport);

            REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
            paused = true;
            Set<String> duringOutage = event("during-outage");
            first.transport.publish(duringOutage);

            assertThat(local.poll(1, TimeUnit.SECONDS)).isEqualTo(duringOutage);
            assertThat(remote.poll(200, TimeUnit.MILLISECONDS)).isNull();
            awaitState(first.transport, RedisLiveBus.State.DEGRADED);

            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
            paused = false;
            awaitRemoteDelivery(first.transport, remote);
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (everythingRemote.stream().noneMatch(set -> set.containsAll(duringOutage)) && System.nanoTime() < deadline) Thread.sleep(10);
            assertThat(everythingRemote).as("the publish that failed during the outage is resent").anyMatch(set -> set.containsAll(duringOutage));
        } finally {
            if (paused) REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }

    @Test
    void reportsAGapWhenTheSubscriptionIsRestored() throws Exception {
        try (Fixture fixture = fixture()) {
            var gaps = new java.util.concurrent.atomic.AtomicInteger();
            fixture.transport.subscribeGaps(gaps::incrementAndGet);
            awaitUp(fixture.transport);
            int before = gaps.get();

            REDIS.execInContainer("redis-cli", "CLIENT", "KILL", "TYPE", "pubsub");

            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (gaps.get() == before && System.nanoTime() < deadline) Thread.sleep(10);
            assertThat(gaps.get()).as("gap after resubscribe").isGreaterThan(before);
        }
    }

    private static Set<String> event(String id) {
        return Set.of(id);
    }

    private static Fixture fixture() {
        RedisStandaloneConfiguration server = new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379));
        LettuceClientConfiguration client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(1)).build();
        LettuceConnectionFactory connection = new LettuceConnectionFactory(server, client);
        connection.afterPropertiesSet();
        StringRedisTemplate redis = new StringRedisTemplate(connection);
        redis.afterPropertiesSet();
        return new Fixture(connection, new RedisLiveBus(redis, new ObjectMapper(), "test-invalidations"));
    }

    private static void awaitUp(RedisLiveBus transport) throws InterruptedException {
        awaitState(transport, RedisLiveBus.State.UP);
    }

    private static void awaitState(RedisLiveBus transport, RedisLiveBus.State state)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (transport.state() != state && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(transport.state()).isEqualTo(state);
    }

    private static void awaitRemoteDelivery(
            RedisLiveBus publisher, LinkedBlockingQueue<Set<String>> remote)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        int attempt = 0;
        while (System.nanoTime() < deadline) {
            Set<String> event = event("after-recovery-" + attempt++);
            publisher.publish(event);
            // Earlier attempts that failed are resent too, so skip whatever arrives before this one.
            for (Set<String> received; (received = remote.poll(250, TimeUnit.MILLISECONDS)) != null; )
                if (received.containsAll(event)) return;
        }
        throw new AssertionError("Cross-instance delivery did not recover");
    }

    private record Fixture(LettuceConnectionFactory connection, RedisLiveBus transport) implements AutoCloseable {
        @Override public void close() {
            transport.close();
            connection.destroy();
        }
    }
}
