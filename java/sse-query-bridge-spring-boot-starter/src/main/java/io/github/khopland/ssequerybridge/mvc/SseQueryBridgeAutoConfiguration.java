package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InMemoryBus;
import io.github.khopland.ssequerybridge.LiveBus;
import io.github.khopland.ssequerybridge.LiveHub;
import io.github.khopland.ssequerybridge.TagTokens;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration
@ConditionalOnClass(SseEmitter.class)
@ConditionalOnProperty(prefix = "sse-query-bridge", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SseQueryBridgeProperties.class)
public class SseQueryBridgeAutoConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(SseQueryBridgeAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(LiveBus.class)
    @ConditionalOnProperty(prefix = "sse-query-bridge", name = "provider", havingValue = "memory", matchIfMissing = true)
    InMemoryBus inMemoryLiveBus() { return new InMemoryBus(); }

    @Bean @ConditionalOnMissingBean
    Clock sseQueryBridgeClock() { return Clock.systemUTC(); }

    @Bean @ConditionalOnMissingBean
    BridgeMetrics bridgeMetrics(ObjectProvider<MeterRegistry> registry) { return new BridgeMetrics(registry.getIfAvailable()); }

    @Bean @ConditionalOnMissingBean
    LiveSubjectResolver liveSubjectResolver() { return LiveSubjectResolver.principalName(); }

    @Bean(destroyMethod = "close") @ConditionalOnMissingBean
    LiveHub liveHub(LiveBus bus, SseQueryBridgeProperties properties, Clock clock) {
        return LiveHub.builder(bus, secret(properties, bus))
            .clock(clock)
            .tokenTtl(properties.getTokenTtl())
            .catchUpWindow(properties.getCatchUpWindow())
            .clockSkew(properties.getClockSkew())
            .maxTokensPerStream(properties.getMaxTokensPerStream())
            .maxTagsPerToken(properties.getMaxTagsPerToken())
            .maxTagsPerStream(properties.getMaxTagsPerStream())
            .build();
    }

    @Bean @ConditionalOnMissingBean
    Live live(LiveHub hub, LiveSubjectResolver subjects, Clock clock, BridgeMetrics metrics) {
        return new Live(hub, subjects, clock, metrics);
    }

    @Bean @ConditionalOnMissingBean
    LiveController liveController(LiveHub hub, LiveSubjectResolver subjects, SseQueryBridgeProperties properties,
                                  BridgeMetrics metrics, ObjectMapper json) {
        return new LiveController(hub, subjects, properties, metrics, json);
    }

    @Bean
    FilterRegistrationBean<LiveRequestFilter> liveRequestFilter(Clock clock) {
        var registration = new FilterRegistrationBean<>(new LiveRequestFilter(clock));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    static byte[] secret(SseQueryBridgeProperties properties, LiveBus bus) {
        var configured = properties.getSecret();
        if (configured != null && !configured.isBlank()) {
            var bytes = configured.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < TagTokens.MIN_SECRET_BYTES)
                throw new IllegalStateException("sse-query-bridge.secret must be at least " + TagTokens.MIN_SECRET_BYTES + " bytes");
            return bytes;
        }
        if (!(bus instanceof InMemoryBus))
            throw new IllegalStateException("sse-query-bridge.secret is required when invalidations cross nodes: "
                + "every node must verify tokens the others signed");
        LOG.info("No sse-query-bridge.secret configured; using a random per-process secret (single node only)");
        var random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }
}
