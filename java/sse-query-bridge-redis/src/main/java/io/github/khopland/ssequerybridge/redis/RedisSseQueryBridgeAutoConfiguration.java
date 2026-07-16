package io.github.khopland.ssequerybridge.redis;

import io.github.khopland.ssequerybridge.InvalidationPublisher;
import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;

/** Activates the multi-instance transport only when Redis is explicitly selected. */
@AutoConfiguration(beforeName = "io.github.khopland.ssequerybridge.mvc.SseQueryBridgeAutoConfiguration")
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnProperty(prefix = "sse-query-bridge", name = "enabled", matchIfMissing = true)
@ConditionalOnProperty(prefix = "sse-query-bridge", name = "provider", havingValue = "redis")
@EnableConfigurationProperties(RedisSseQueryBridgeProperties.class)
public class RedisSseQueryBridgeAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean({InvalidationPublisher.class, InvalidationSubscriber.class})
    RedisPubSubTransport redisPubSubTransport(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            RedisSseQueryBridgeProperties properties,
            ObjectProvider<MeterRegistry> registry) {
        return new RedisPubSubTransport(redis, objectMapper, properties.validatedChannel(),
                properties.getMaxMessageBytes(), new RedisBridgeMetrics(registry.getIfAvailable()));
    }
}
