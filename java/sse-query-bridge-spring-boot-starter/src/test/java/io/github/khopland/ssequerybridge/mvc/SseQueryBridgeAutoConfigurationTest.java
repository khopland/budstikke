package io.github.khopland.ssequerybridge.mvc;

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
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import static org.assertj.core.api.Assertions.assertThat;

class SseQueryBridgeAutoConfigurationTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, SseQueryBridgeAutoConfiguration.class));

    @Test void configuresOverrideableMvcBridge() {
        runner.run(context -> assertThat(context).hasSingleBean(InvalidationPublisher.class)
            .hasSingleBean(InvalidationSubscriber.class).hasSingleBean(UpdateNotifier.class).hasSingleBean(SseUpdateController.class));
        runner.withUserConfiguration(Policy.class).run(context -> assertThat(context)
            .getBean(TopicAccessPolicy.class).isSameAs(context.getBean("tenantPolicy")));
        runner.withUserConfiguration(Custom.class).run(context -> assertThat(context)
            .getBean(InvalidationPublisher.class).isSameAs(context.getBean("customPublisher")));
    }

    @Test void canBeDisabled() {
        runner.withPropertyValues("sse-query-bridge.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(UpdateNotifier.class));
    }

    @Test void isolatesAndReportsSubscriberFailures() {
        runner.withUserConfiguration(Metrics.class).run(context -> {
            var subscriber = context.getBean(InvalidationSubscriber.class);
            var publisher = context.getBean(InvalidationPublisher.class);
            var delivered = new AtomicInteger();
            subscriber.subscribe(Set.of("orders"), event -> { throw new IllegalStateException("broken subscriber"); });
            subscriber.subscribe(Set.of("orders"), event -> delivered.incrementAndGet());

            publisher.publish(new InvalidationEvent(1, "event-1", "orders", Instant.EPOCH));
            publisher.publish(new InvalidationEvent(1, "event-2", "orders", Instant.EPOCH));

            assertThat(delivered).hasValue(2);
            assertThat(context.getBean(SimpleMeterRegistry.class)
                .counter("sse.query.bridge.subscriber.failures").count()).isEqualTo(1);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class Custom { @Bean InvalidationPublisher customPublisher() { return event -> {}; } }
    @Configuration(proxyBeanMethods = false)
    static class Metrics { @Bean SimpleMeterRegistry meterRegistry() { return new SimpleMeterRegistry(); } }
    @Configuration(proxyBeanMethods = false)
    static class Policy { @Bean TopicAccessPolicy tenantPolicy() { return (principal, topics) -> false; } }
}
