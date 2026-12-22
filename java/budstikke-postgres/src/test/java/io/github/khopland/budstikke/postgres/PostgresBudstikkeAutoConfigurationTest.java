package io.github.khopland.budstikke.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.khopland.budstikke.InMemoryBus;
import io.github.khopland.budstikke.LiveBus;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.AbstractDataSource;

class PostgresBudstikkeAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
            PostgresBudstikkeAutoConfiguration.class, PostgresBudstikkeHealthAutoConfiguration.class));

    @Test
    void staysInactiveForTheMemoryDefault() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(PostgresLiveBus.class).doesNotHaveBean("budstikkeHealthIndicator"));
    }

    @Test
    void backsOffFromACustomBus() {
        runner.withPropertyValues("budstikke.provider=postgres").withBean(LiveBus.class, InMemoryBus::new)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(PostgresLiveBus.class).doesNotHaveBean("budstikkeHealthIndicator"));
    }

    @Test
    void startsAndDeliversLocallyWhilePostgresIsDown() {
        runner.withPropertyValues("budstikke.provider=postgres").withBean(DataSource.class, () -> {
            var unreachable = new PGSimpleDataSource();
            unreachable.setUrl("jdbc:postgresql://127.0.0.1:1/none");
            unreachable.setUser("none");
            return unreachable;
        }).run(context -> {
            var received = new CopyOnWriteArrayList<Set<String>>();
            var bus = context.getBean(PostgresLiveBus.class);
            bus.subscribe(received::add);
            bus.publish(Set.of("orders"));
            assertThat(received).containsExactly(Set.of("orders"));
        });
    }

    @Test
    void explainsWhatIsMissing() {
        var postgres = runner.withPropertyValues("budstikke.provider=postgres");
        postgres.run(context -> assertThat(context.getStartupFailure()).rootCause()
                .hasMessageContaining("needs a single (or @Primary) DataSource"));
        postgres.withBean(DataSource.class, OpaqueDataSource::new).run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("set budstikke.postgres.url"));
    }

    @Test
    void refusesChannelsPostgresCannotListenOn() {
        for (var channel : new String[] {"", "budstikke:invalidations", "a\"; DROP TABLE x", "x".repeat(64)})
            runner.withPropertyValues("budstikke.provider=postgres", "budstikke.postgres.channel=" + channel)
                    .run(context -> assertThat(context).hasFailed());
    }

    private static final class OpaqueDataSource extends AbstractDataSource {
        @Override public java.sql.Connection getConnection() { throw new UnsupportedOperationException(); }
        @Override public java.sql.Connection getConnection(String username, String password) { return getConnection(); }
    }
}
