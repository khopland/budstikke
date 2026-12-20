package io.github.khopland.ssequerybridge.mvc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.khopland.ssequerybridge.LiveBus;
import io.github.khopland.ssequerybridge.LiveHub;
import io.github.khopland.ssequerybridge.Subscription;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class SseQueryBridgeAutoConfigurationTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, SseQueryBridgeAutoConfiguration.class));

    @Test void configuresASingleNodeBridgeWithoutASecret() {
        runner.run(context -> assertThat(context).hasNotFailed()
            .hasSingleBean(LiveBus.class).hasSingleBean(LiveHub.class).hasSingleBean(Live.class)
            .hasSingleBean(LiveController.class).hasSingleBean(LiveSubjectResolver.class));
    }

    @Test void aCustomBusRequiresASharedSecret() {
        runner.withUserConfiguration(CustomBus.class).run(context -> assertThat(context).hasFailed()
            .getFailure().rootCause().hasMessageContaining("sse-query-bridge.secret is required"));
        runner.withUserConfiguration(CustomBus.class)
            .withPropertyValues("sse-query-bridge.secret=0123456789abcdef0123456789abcdef")
            .run(context -> assertThat(context).hasNotFailed().getBean(LiveBus.class).isSameAs(context.getBean("customBus")));
    }

    @Test void rejectsShortSecrets() {
        runner.withPropertyValues("sse-query-bridge.secret=short").run(context -> assertThat(context).hasFailed()
            .getFailure().rootCause().hasMessageContaining("at least 32 bytes"));
    }

    @Test void subjectsCanBeCustomized() {
        runner.withUserConfiguration(CustomSubject.class).run(context -> assertThat(context)
            .getBean(LiveSubjectResolver.class).isSameAs(context.getBean("tenantSubject")));
    }

    @Test void canBeDisabled() {
        runner.withPropertyValues("sse-query-bridge.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(Live.class).doesNotHaveBean(LiveHub.class));
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomBus {
        @Bean LiveBus customBus() {
            return new LiveBus() {
                @Override public void publish(Set<String> tags) {}
                @Override public Subscription subscribe(Consumer<Set<String>> listener) { return () -> {}; }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomSubject {
        @Bean LiveSubjectResolver tenantSubject() { return request -> "tenant"; }
    }
}
