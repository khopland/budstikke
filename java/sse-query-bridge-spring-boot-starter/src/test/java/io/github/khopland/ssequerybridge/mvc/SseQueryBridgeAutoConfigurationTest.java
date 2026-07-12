package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InvalidationPublisher;
import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import static org.assertj.core.api.Assertions.assertThat;

class SseQueryBridgeAutoConfigurationTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(SseQueryBridgeAutoConfiguration.class));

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

    @Configuration(proxyBeanMethods = false)
    static class Custom { @Bean InvalidationPublisher customPublisher() { return event -> {}; } }
    @Configuration(proxyBeanMethods = false)
    static class Policy { @Bean TopicAccessPolicy tenantPolicy() { return (principal, topics) -> false; } }
}
