package com.github.khopland.ssequerybridge.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.khopland.ssequerybridge.UpdateEventPublisher;
import com.github.khopland.ssequerybridge.UpdateEventSubscriber;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StreamOperations;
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
                        "sse-query-bridge.redis.key=test-updates",
                        "sse-query-bridge.redis.max-length=123")
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisStreamUpdateTransport.class);
                    assertThat(context).hasSingleBean(UpdateEventPublisher.class);
                    assertThat(context).hasSingleBean(UpdateEventSubscriber.class);
                    RedisSseQueryBridgeProperties properties = context.getBean(RedisSseQueryBridgeProperties.class);
                    assertThat(properties.getKey()).isEqualTo("test-updates");
                    assertThat(properties.getMaxLength()).isEqualTo(123);
                });
    }

    @Test
    void staysInactiveForTheMemoryDefault() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .run(context -> assertThat(context).doesNotHaveBean(RedisStreamUpdateTransport.class));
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

    @Configuration(proxyBeanMethods = false)
    static class RedisTemplateDependency {
        @Bean
        @SuppressWarnings({"unchecked", "rawtypes"})
        StringRedisTemplate stringRedisTemplate() {
            StringRedisTemplate template = mock(StringRedisTemplate.class);
            when(template.<String, String>opsForStream()).thenReturn(mock(StreamOperations.class));
            return template;
        }
    }
}
