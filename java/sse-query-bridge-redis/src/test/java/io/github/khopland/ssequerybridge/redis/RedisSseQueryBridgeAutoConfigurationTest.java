package io.github.khopland.ssequerybridge.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.khopland.ssequerybridge.LiveBus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

class RedisSseQueryBridgeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class, RedisSseQueryBridgeAutoConfiguration.class));

    @Test
    void createsTheRedisBusOnlyWhenExplicitlySelected() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues(
                        "sse-query-bridge.provider=redis",
                        "sse-query-bridge.redis.channel=test-invalidations",
                        "sse-query-bridge.redis.max-message-bytes=256")
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisLiveBus.class).hasSingleBean(LiveBus.class);
                    var properties = context.getBean(RedisSseQueryBridgeProperties.class);
                    assertThat(properties.getChannel()).isEqualTo("test-invalidations");
                    assertThat(properties.getMaxMessageBytes()).isEqualTo(256);
                });
    }

    @Test
    void staysInactiveForTheMemoryDefault() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .run(context -> assertThat(context).doesNotHaveBean(RedisLiveBus.class));
    }

    @Test
    void redisSelectionFailsWhenStringRedisTemplateIsUnavailable() {
        runner.withPropertyValues("sse-query-bridge.provider=redis")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasMessageContaining("StringRedisTemplate");
                });
    }

    @Test
    void deliversLocallyEvenWhenRedisIsDown() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("sse-query-bridge.provider=redis")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var received = new CopyOnWriteArrayList<Set<String>>();
                    bus.subscribe(received::add);

                    bus.publish(Set.of("orders"));

                    assertThat(received).containsExactly(Set.of("orders"));
                });
    }

    @Test
    void dropsInvalidOversizedAndOwnMessagesAndContinues() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("sse-query-bridge.provider=redis", "sse-query-bridge.redis.max-message-bytes=256")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var mapper = context.getBean(ObjectMapper.class);
                    var received = new CopyOnWriteArrayList<Set<String>>();
                    bus.subscribe(received::add);
                    bus.onChannelSubscribed(new byte[0], 1);

                    bus.onMessage(message(new byte[257]), null);
                    assertThat(bus.state()).isEqualTo(RedisLiveBus.State.DEGRADED);
                    bus.onMessage(message(mapper.writeValueAsBytes(new RedisLiveBus.Envelope(" ", List.of("orders")))), null);
                    bus.onMessage(message(mapper.writeValueAsBytes(new RedisLiveBus.Envelope("other", List.of("bad tag")))), null);
                    assertThat(received).isEmpty();

                    bus.onMessage(message(mapper.writeValueAsBytes(new RedisLiveBus.Envelope("other", List.of("orders")))), null);
                    assertThat(received).containsExactly(Set.of("orders"));
                    assertThat(bus.state()).isEqualTo(RedisLiveBus.State.UP);
                });
    }

    private static Message message(byte[] body) {
        var message = mock(Message.class);
        when(message.getBody()).thenReturn(body);
        return message;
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
