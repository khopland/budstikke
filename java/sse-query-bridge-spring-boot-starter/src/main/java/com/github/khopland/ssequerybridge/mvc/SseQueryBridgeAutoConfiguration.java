package com.github.khopland.ssequerybridge.mvc;

import com.github.khopland.ssequerybridge.UpdateEventPublisher;
import com.github.khopland.ssequerybridge.UpdateEventSubscriber;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@AutoConfiguration
@ConditionalOnClass(SseEmitter.class)
@ConditionalOnProperty(prefix = "sse-query-bridge", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SseQueryBridgeProperties.class)
public class SseQueryBridgeAutoConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "sse-query-bridge", name = "provider", havingValue = "memory", matchIfMissing = true)
    @ConditionalOnMissingBean(InMemoryUpdateBroker.class)
    InMemoryUpdateBroker inMemoryUpdateBroker() { return new InMemoryUpdateBroker(); }

    @Bean
    @ConditionalOnMissingBean(UpdateEventPublisher.class)
    UpdateEventPublisher inMemoryUpdateEventPublisher(InMemoryUpdateBroker broker) {
        return broker::publish;
    }

    @Bean
    @ConditionalOnMissingBean(UpdateEventSubscriber.class)
    UpdateEventSubscriber inMemoryUpdateEventSubscriber(InMemoryUpdateBroker broker) {
        return broker::subscribe;
    }

    @Bean @ConditionalOnMissingBean
    Clock sseQueryBridgeClock() { return Clock.systemUTC(); }

    @Bean @ConditionalOnMissingBean
    UpdateNotifier updateNotifier(UpdateEventPublisher publisher, Clock clock) {
        return new UpdateNotifier(publisher, clock);
    }

    @Bean @ConditionalOnMissingBean
    SseUpdateController sseUpdateController(UpdateEventSubscriber subscriber, SseQueryBridgeProperties properties) {
        return new SseUpdateController(subscriber, properties);
    }
}
