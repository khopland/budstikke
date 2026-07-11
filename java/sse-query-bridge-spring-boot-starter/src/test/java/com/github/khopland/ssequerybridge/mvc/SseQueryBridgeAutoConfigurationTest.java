package com.github.khopland.ssequerybridge.mvc;

import com.github.khopland.ssequerybridge.UpdateEventPublisher;
import com.github.khopland.ssequerybridge.UpdateEventSubscriber;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import static org.assertj.core.api.Assertions.assertThat;

class SseQueryBridgeAutoConfigurationTest {
    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(SseQueryBridgeAutoConfiguration.class));

    @Test void configuresMvcBridgeWithInMemoryDefaults() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(InMemoryUpdateBroker.class)
                .hasSingleBean(UpdateEventPublisher.class)
                .hasSingleBean(UpdateEventSubscriber.class)
                .hasSingleBean(UpdateNotifier.class)
                .hasSingleBean(SseUpdateController.class);
        });
    }

    @Test void canBeDisabled() {
        contextRunner.withPropertyValues("sse-query-bridge.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(UpdateNotifier.class));
    }

    @Test void supportsAUserProvidedPublisherOnly() {
        contextRunner.withUserConfiguration(PublisherConfiguration.class).run(context -> assertThat(context)
            .hasSingleBean(UpdateEventPublisher.class)
            .hasSingleBean(UpdateEventSubscriber.class)
            .hasSingleBean(UpdateNotifier.class)
            .hasSingleBean(SseUpdateController.class));
    }

    @Test void supportsAUserProvidedSubscriberOnly() {
        contextRunner.withUserConfiguration(SubscriberConfiguration.class).run(context -> assertThat(context)
            .hasSingleBean(UpdateEventPublisher.class)
            .hasSingleBean(UpdateEventSubscriber.class)
            .hasSingleBean(UpdateNotifier.class)
            .hasSingleBean(SseUpdateController.class));
    }

    @Configuration(proxyBeanMethods = false)
    static class PublisherConfiguration {
        @Bean UpdateEventPublisher customPublisher() { return event -> {}; }
    }

    @Configuration(proxyBeanMethods = false)
    static class SubscriberConfiguration {
        @Bean UpdateEventSubscriber customSubscriber() { return (topics, consumer) -> () -> {}; }
    }
}
