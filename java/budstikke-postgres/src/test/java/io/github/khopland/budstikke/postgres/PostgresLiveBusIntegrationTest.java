package io.github.khopland.budstikke.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.zaxxer.hikari.HikariDataSource;
import io.github.khopland.budstikke.LiveBus;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers(disabledWithoutDocker = true)
class PostgresLiveBusIntegrationTest {
    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:17-alpine"))
            .withEnv("POSTGRES_PASSWORD", "secret")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2));

    @Test
    void deliversEachSetOnceOnEveryNode() throws Exception {
        try (var first = bus("exchange"); var second = bus("exchange")) {
            var onFirst = received(first);
            var onSecond = received(second);
            awaitUp(first, second);

            first.publish(Set.of("orders", "list:42"));

            await(() -> !onSecond.isEmpty());
            Thread.sleep(200);
            assertThat(onSecond).containsExactly(Set.of("orders", "list:42"));
            assertThat(onFirst).as("no echo").containsExactly(Set.of("orders", "list:42"));
        }
    }

    @Test
    void keepsChannelsApart() throws Exception {
        try (var first = bus("App_One"); var other = bus("app_one"); var second = bus("App_One")) {
            var onOther = received(other);
            var onSecond = received(second);
            awaitUp(first, other, second);

            first.publish(Set.of("orders"));

            await(() -> !onSecond.isEmpty());
            assertThat(onOther).isEmpty();
        }
    }

    @Test
    void splitsSetsLargerThanOneNotification() throws Exception {
        var tags = IntStream.range(0, 1_000).mapToObj(i -> "tag:" + "x".repeat(120) + i).collect(Collectors.toSet());
        try (var first = bus("large"); var second = bus("large")) {
            var onSecond = received(second);
            awaitUp(first, second);

            first.publish(tags);

            await(() -> union(onSecond).size() == tags.size());
            assertThat(union(onSecond)).isEqualTo(tags);
            assertThat(onSecond).hasSizeGreaterThan(1);
        }
    }

    @Test
    void sendsWhatIsQueuedBeforeClosing() throws Exception {
        try (var second = bus("closing")) {
            var onSecond = received(second);
            awaitUp(second);
            try (var first = bus("closing")) {
                first.publish(Set.of("last-words"));
            }
            await(() -> onSecond.contains(Set.of("last-words")));
        }
    }

    @Test
    void dropsMalformedMessagesAndContinues() throws Exception {
        try (var bus = bus("malformed")) {
            var received = received(bus);
            awaitUp(bus);
            for (var payload : List.of("", "not json", "{\"source\":\" \",\"tags\":[\"a\"],\"gap\":false}",
                    "{\"source\":\"other\",\"tags\":[\"bad tag\"],\"gap\":false}", "{\"source\":\"other\",\"tags\":[],\"gap\":false}"))
                sql("SELECT pg_notify('malformed', '" + payload + "')");
            sql("SELECT pg_notify('malformed', '{\"source\":\"other\",\"tags\":[\"orders\"],\"gap\":false}')");

            await(() -> !received.isEmpty());
            assertThat(received).containsExactly(Set.of("orders"));
            assertThat(bus.state()).isEqualTo(PostgresLiveBus.State.UP);
        }
    }

    @Test
    void reportsAGapWhenTheListeningConnectionIsRestored() throws Exception {
        try (var first = bus("killed"); var second = bus("killed")) {
            var gaps = new AtomicInteger();
            second.subscribeGaps(gaps::incrementAndGet);
            var onSecond = received(second);
            awaitUp(first, second);
            first.publish(Set.of("before"));
            await(() -> !onSecond.isEmpty());
            int before = gaps.get();

            terminateOtherConnections();

            await(() -> gaps.get() > before);
            first.publish(Set.of("after"));
            await(() -> onSecond.contains(Set.of("after")));
            awaitUp(first, second);
        }
    }

    @Test
    void noticesASilentOutageKeepsLocalDeliveryAndCatchesUp() throws Exception {
        try (var first = bus("outage"); var second = bus("outage")) {
            var onFirst = received(first);
            var onSecond = received(second);
            var gaps = new AtomicInteger();
            awaitUp(first, second);
            second.subscribeGaps(gaps::incrementAndGet);
            POSTGRES.getDockerClient().pauseContainerCmd(POSTGRES.getContainerId()).exec();
            try {
                assertTimeoutPreemptively(Duration.ofSeconds(1), () -> first.publish(Set.of("during")));
                assertThat(onFirst).containsExactly(Set.of("during"));
                await(() -> first.state() == PostgresLiveBus.State.DEGRADED
                        && second.state() == PostgresLiveBus.State.DEGRADED);
            } finally {
                POSTGRES.getDockerClient().unpauseContainerCmd(POSTGRES.getContainerId()).exec();
            }
            awaitUp(first, second);
            // Sent again before the other node listened again, it is lost; the gap that node reports covers it.
            await(() -> union(onSecond).contains("during") || gaps.get() > 0);
            first.publish(Set.of("after"));
            await(() -> union(onSecond).contains("after"));
        }
    }

    @Test
    void retriesWhatItCouldNotSend() throws Exception {
        var down = new java.util.concurrent.atomic.AtomicBoolean();
        try (var second = bus("retry"); var first = new PostgresLiveBus(() -> {
            if (down.get()) throw new SQLException("down");
            return direct().getConnection();
        }, tools.jackson.databind.json.JsonMapper.shared(), "retry", PostgresBridgeMetrics.NONE)) {
            var onSecond = received(second);
            awaitUp(first, second);
            down.set(true); // The listener has its connection; the sender has not opened one yet.

            first.publish(Set.of("a"));
            await(() -> first.state() == PostgresLiveBus.State.DEGRADED);
            first.publish(Set.of("b"));
            assertThat(onSecond).isEmpty();
            down.set(false);

            await(() -> union(onSecond).equals(Set.of("a", "b")));
            assertThat(first.state()).isEqualTo(PostgresLiveBus.State.UP);
        }
    }

    @Test
    void tellsOtherNodesToResyncWhenTooManyTagsAreWaiting() throws Exception {
        var tags = IntStream.rangeClosed(0, PostgresLiveBus.MAX_UNSENT_TAGS).mapToObj(i -> "tag:" + i).collect(Collectors.toSet());
        try (var first = bus("overflow"); var second = bus("overflow")) {
            var gaps = new AtomicInteger();
            var onSecond = received(second);
            awaitUp(first, second);
            second.subscribeGaps(gaps::incrementAndGet);

            first.publish(tags);

            await(() -> gaps.get() == 1);
            assertThat(onSecond).isEmpty();
        }
    }

    /** A write publishes after commit, while it still holds its connection. */
    @Test
    void neverWaitsForTheApplicationsPool() {
        try (var pool = pool(1)) {
            runner(pool).run(context -> {
                var bus = context.getBean(PostgresLiveBus.class);
                try (var other = bus("budstikke_invalidations"); var write = pool.getConnection()) {
                    var onOther = received(other);
                    awaitUp(bus, other);
                    assertTimeoutPreemptively(Duration.ofSeconds(1), () -> bus.publish(Set.of("orders")));
                    await(() -> !onOther.isEmpty());
                    assertThat(write.isValid(1)).isTrue();
                }
                assertThat(pool.getHikariPoolMXBean().getTotalConnections()).isEqualTo(1);
            });
        }
    }

    @Test
    void reportsHealthAndMetrics() {
        try (var pool = pool(1)) {
            runner(pool).withBean(MeterRegistry.class, SimpleMeterRegistry::new).run(context -> {
                assertThat(context).hasSingleBean(LiveBus.class);
                var bus = context.getBean(PostgresLiveBus.class);
                awaitUp(bus);
                var registry = context.getBean(MeterRegistry.class);
                assertThat(registry.get("budstikke.postgres.state").gauge().value()).isEqualTo(1);
                var health = context.getBean("budstikkeHealthIndicator", HealthIndicator.class);
                assertThat(health.health().getStatus().getCode()).isEqualTo("UP");
                bus.close();
                assertThat(health.health().getStatus().getCode()).isEqualTo("DEGRADED");
                assertThat(health.health().getDetails()).containsEntry("state", PostgresLiveBus.State.CLOSED);
            });
        }
    }

    @Test
    void usesItsOwnUrlWhenConfigured() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PostgresBudstikkeAutoConfiguration.class))
                .withPropertyValues("budstikke.provider=postgres", "budstikke.postgres.url=" + url(),
                        "budstikke.postgres.username=postgres", "budstikke.postgres.password=secret")
                .run(context -> awaitUp(context.getBean(PostgresLiveBus.class)));
    }

    @Test
    void closingReleasesItsConnections() throws Exception {
        try (var bus = bus("released")) {
            awaitUp(bus);
            bus.publish(Set.of("a"));
            await(() -> count("true") == 2);
        }
        await(() -> count("true") == 0);
    }

    private static ApplicationContextRunner runner(HikariDataSource pool) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PostgresBudstikkeAutoConfiguration.class, PostgresBudstikkeHealthAutoConfiguration.class))
                .withBean(javax.sql.DataSource.class, () -> pool)
                .withPropertyValues("budstikke.provider=postgres");
    }

    private static HikariDataSource pool(int size) {
        var pool = new HikariDataSource();
        pool.setJdbcUrl(url());
        pool.setUsername("postgres");
        pool.setPassword("secret");
        pool.setMaximumPoolSize(size);
        return pool;
    }

    private static PostgresLiveBus bus(String channel) { return new PostgresLiveBus(direct(), channel); }

    private static PGSimpleDataSource direct() {
        var dataSource = new PGSimpleDataSource();
        dataSource.setUrl(url());
        dataSource.setUser("postgres");
        dataSource.setPassword("secret");
        return dataSource;
    }

    private static String url() {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/postgres";
    }

    private static CopyOnWriteArrayList<Set<String>> received(LiveBus bus) {
        var received = new CopyOnWriteArrayList<Set<String>>();
        bus.subscribe(received::add);
        return received;
    }

    private static Set<String> union(Collection<Set<String>> sets) {
        return sets.stream().flatMap(Set::stream).collect(Collectors.toSet());
    }

    private static void sql(String statement) throws SQLException {
        try (var connection = DriverManager.getConnection(url(), "postgres", "secret"); var s = connection.createStatement()) {
            s.execute(statement);
        }
    }

    private static void terminateOtherConnections() throws SQLException {
        sql("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE backend_type = 'client backend' AND pid <> pg_backend_pid()");
    }

    private static long count(String condition) {
        try (var connection = DriverManager.getConnection(url(), "postgres", "secret"); var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'client backend' "
                     + "AND pid <> pg_backend_pid() AND (" + condition + ")")) {
            result.next();
            return result.getLong(1);
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void awaitUp(PostgresLiveBus... buses) throws InterruptedException {
        for (var bus : buses) await(() -> bus.state() == PostgresLiveBus.State.UP);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
