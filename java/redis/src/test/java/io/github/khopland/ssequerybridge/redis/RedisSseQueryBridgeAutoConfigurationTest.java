package io.github.khopland.ssequerybridge.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.InvalidationPublisher;
import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

class RedisSseQueryBridgeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class, RedisSseQueryBridgeAutoConfiguration.class));

    @Test
    void createsRedisTransportOnlyWhenExplicitlySelected() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues(
                        "sse-query-bridge.provider=redis",
                        "sse-query-bridge.redis.channel=test-invalidations")
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisPubSubTransport.class);
                    assertThat(context).hasSingleBean(InvalidationPublisher.class);
                    assertThat(context).hasSingleBean(InvalidationSubscriber.class);
                    RedisSseQueryBridgeProperties properties = context.getBean(RedisSseQueryBridgeProperties.class);
                    assertThat(properties.getChannel()).isEqualTo("test-invalidations");
                });
    }

    @Test
    void staysInactiveForTheMemoryDefault() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .run(context -> assertThat(context).doesNotHaveBean(RedisPubSubTransport.class));
    }

    @Test
    void redisSelectionFailsWhenStringRedisTemplateIsUnavailable() {
        runner.withPropertyValues("sse-query-bridge.provider=redis")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("StringRedisTemplate");
                });
    }

    @Test
    void isolatesLocalSubscriberFailuresFromRedisHealth() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("sse-query-bridge.provider=redis")
                .run(context -> {
                    var transport = context.getBean(RedisPubSubTransport.class);
                    var delivered = new AtomicInteger();
                    transport.onChannelSubscribed(new byte[0], 1);
                    transport.subscribe(Set.of("orders"), event -> { throw new IllegalStateException("broken subscriber"); });
                    transport.subscribe(Set.of("orders"), event -> delivered.incrementAndGet());

                    transport.publish(new InvalidationEvent(1, "event-1", "orders", Instant.EPOCH));
                    transport.publish(new InvalidationEvent(1, "event-2", "orders", Instant.EPOCH));

                    assertThat(delivered).hasValue(2);
                    assertThat(transport.state()).isEqualTo(RedisPubSubTransport.State.UP);
                    assertThat(context.getBean(SimpleMeterRegistry.class)
                            .counter("sse.query.bridge.subscriber.failures").count()).isEqualTo(1);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class RedisTemplateDependency {
        @Bean
        SimpleMeterRegistry meterRegistry() { return new SimpleMeterRegistry(); }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            StringRedisTemplate template = mock(StringRedisTemplate.class);
            when(template.getConnectionFactory()).thenReturn(mock(RedisConnectionFactory.class));
            return template;
        }
    }
}
