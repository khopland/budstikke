package io.github.khopland.budstikke.redis;

import io.github.khopland.budstikke.LiveBus;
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
@AutoConfiguration(beforeName = "io.github.khopland.budstikke.mvc.BudstikkeAutoConfiguration")
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnProperty(prefix = "budstikke", name = "enabled", matchIfMissing = true)
@ConditionalOnProperty(prefix = "budstikke", name = "provider", havingValue = "redis")
@EnableConfigurationProperties(RedisBudstikkeProperties.class)
public class RedisBudstikkeAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(LiveBus.class)
    RedisLiveBus redisLiveBus(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            RedisBudstikkeProperties properties,
            ObjectProvider<MeterRegistry> registry) {
        return new RedisLiveBus(redis, objectMapper, properties.validatedChannel(),
                properties.getMaxMessageBytes(), new RedisBridgeMetrics(registry.getIfAvailable()));
    }
}
