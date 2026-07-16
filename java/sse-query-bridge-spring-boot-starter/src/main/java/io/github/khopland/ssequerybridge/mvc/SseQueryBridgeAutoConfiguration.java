package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.ExactTopicFanout;
import io.github.khopland.ssequerybridge.InvalidationPublisher;
import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import java.time.Clock;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration
@ConditionalOnClass(SseEmitter.class)
@ConditionalOnProperty(prefix = "sse-query-bridge", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SseQueryBridgeProperties.class)
public class SseQueryBridgeAutoConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "sse-query-bridge", name = "provider", havingValue = "memory", matchIfMissing = true)
    MemoryFanout memoryFanout(BridgeMetrics metrics) {
        return new MemoryFanout(new ExactTopicFanout(metrics::subscriberFailed));
    }

    @Bean @ConditionalOnMissingBean
    InvalidationPublisher inMemoryInvalidationPublisher(MemoryFanout fanout) { return fanout.value()::publish; }
    @Bean @ConditionalOnMissingBean
    InvalidationSubscriber inMemoryInvalidationSubscriber(MemoryFanout fanout) { return fanout.value()::subscribe; }
    @Bean @ConditionalOnMissingBean
    Clock sseQueryBridgeClock() { return Clock.systemUTC(); }
    @Bean @ConditionalOnMissingBean
    BridgeMetrics bridgeMetrics(ObjectProvider<MeterRegistry> registry) { return new BridgeMetrics(registry.getIfAvailable()); }
    @Bean @ConditionalOnMissingBean
    UpdateNotifier updateNotifier(InvalidationPublisher publisher, Clock clock, BridgeMetrics metrics) { return new UpdateNotifier(publisher, clock, metrics); }
    @Bean @ConditionalOnMissingBean
    TopicAccessPolicy topicAccessPolicy() { return (principal, topics) -> true; }
    @Bean @ConditionalOnMissingBean
    SseUpdateController sseUpdateController(InvalidationSubscriber subscriber, SseQueryBridgeProperties properties,
                                            TopicAccessPolicy topicAccessPolicy, BridgeMetrics metrics,
                                            ObjectMapper objectMapper) {
        return new SseUpdateController(subscriber, properties, topicAccessPolicy, metrics, objectMapper);
    }

    private record MemoryFanout(ExactTopicFanout value) implements AutoCloseable {
        @Override public void close() { value.close(); }
    }
}
