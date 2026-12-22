package io.github.khopland.budstikke.postgres;

import io.github.khopland.budstikke.LiveBus;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Properties;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

/** Activates the multi-instance transport only when Postgres is explicitly selected. */
@AutoConfiguration(beforeName = "io.github.khopland.budstikke.mvc.BudstikkeAutoConfiguration")
@ConditionalOnClass({PGConnection.class, DataSourceBuilder.class})
@ConditionalOnProperty(prefix = "budstikke", name = "enabled", matchIfMissing = true)
@ConditionalOnProperty(prefix = "budstikke", name = "provider", havingValue = "postgres")
@EnableConfigurationProperties(PostgresBudstikkeProperties.class)
public class PostgresBudstikkeAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(LiveBus.class)
    PostgresLiveBus postgresLiveBus(
            ObjectProvider<DataSource> dataSource,
            PostgresBudstikkeProperties properties,
            ObjectProvider<MeterRegistry> registry) {
        return new PostgresLiveBus(connections(properties, dataSource), JsonMapper.shared(), properties.getChannel(),
                new PostgresBridgeMetrics(registry.getIfAvailable()));
    }

    /** Opens connections outside the application's pool, so the bus can never use up or wait for it. */
    private static PostgresLiveBus.Connections connections(
            PostgresBudstikkeProperties properties, ObjectProvider<DataSource> dataSource) {
        if (StringUtils.hasText(properties.getUrl())) {
            var direct = unpooled(DataSourceBuilder.create().url(properties.getUrl())
                    .username(properties.getUsername()).password(properties.getPassword()));
            return direct::getConnection;
        }
        var application = dataSource.getIfUnique();
        if (application == null)
            throw new IllegalStateException("budstikke.provider=postgres needs a single (or @Primary) DataSource, "
                    + "or budstikke.postgres.url");
        try {
            unpooled(DataSourceBuilder.derivedFrom(application));
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Could not read the connection settings of the application's DataSource; "
                    + "set budstikke.postgres.url, username and password", failure);
        }
        // Derived again for every connection, so credentials rotated on the pool are picked up.
        return () -> unpooled(DataSourceBuilder.derivedFrom(application)).getConnection();
    }

    private static SimpleDriverDataSource unpooled(DataSourceBuilder<?> builder) {
        var direct = builder.type(SimpleDriverDataSource.class).build();
        var defaults = new Properties(); // The URL's own parameters win over these.
        defaults.setProperty("ApplicationName", "budstikke");
        defaults.setProperty("loginTimeout", "10");
        direct.setConnectionProperties(defaults);
        return direct;
    }
}
