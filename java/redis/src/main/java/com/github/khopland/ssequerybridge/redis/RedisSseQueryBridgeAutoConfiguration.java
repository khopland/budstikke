package com.github.khopland.ssequerybridge.redis;

import com.github.khopland.ssequerybridge.UpdateEventPublisher;
import com.github.khopland.ssequerybridge.UpdateEventSubscriber;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

/** Activates the multi-instance transport only when Redis is explicitly selected. */
@AutoConfiguration(beforeName = "com.github.khopland.ssequerybridge.mvc.SseQueryBridgeAutoConfiguration")
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnProperty(prefix = "sse-query-bridge", name = "enabled", matchIfMissing = true)
@ConditionalOnProperty(prefix = "sse-query-bridge", name = "provider", havingValue = "redis")
@EnableConfigurationProperties(RedisSseQueryBridgeProperties.class)
public class RedisSseQueryBridgeAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean({UpdateEventPublisher.class, UpdateEventSubscriber.class})
    RedisStreamUpdateTransport redisStreamUpdateTransport(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            RedisSseQueryBridgeProperties properties) {
        return new RedisStreamUpdateTransport(redis, objectMapper, properties.toSettings());
    }
}
