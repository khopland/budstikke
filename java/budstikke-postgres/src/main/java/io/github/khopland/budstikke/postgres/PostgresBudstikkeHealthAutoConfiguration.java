package io.github.khopland.budstikke.postgres;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;

/**
 * Reports the bus as the {@code budstikke} health component. A bus that is not up is
 * {@code DEGRADED}, which Spring Boot leaves out of the overall status: the node still serves correct
 * data and its own live updates, so taking it out of rotation would only make things worse.
 */
@AutoConfiguration(after = PostgresBudstikkeAutoConfiguration.class)
@ConditionalOnClass({HealthIndicator.class, ConditionalOnEnabledHealthIndicator.class})
@ConditionalOnBean(PostgresLiveBus.class)
@ConditionalOnEnabledHealthIndicator("budstikke")
public class PostgresBudstikkeHealthAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "budstikkeHealthIndicator")
    HealthIndicator budstikkeHealthIndicator(PostgresLiveBus bus) {
        return () -> {
            var state = bus.state();
            var health = state == PostgresLiveBus.State.UP ? Health.up() : Health.status("DEGRADED");
            return health.withDetail("bus", "postgres").withDetail("state", state).build();
        };
    }
}
