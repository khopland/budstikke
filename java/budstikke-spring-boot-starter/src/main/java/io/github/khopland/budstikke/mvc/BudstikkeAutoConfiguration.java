package io.github.khopland.budstikke.mvc;

import io.github.khopland.budstikke.InMemoryBus;
import io.github.khopland.budstikke.LiveBus;
import io.github.khopland.budstikke.LiveHub;
import io.github.khopland.budstikke.TagTokens;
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

@AutoConfiguration
@ConditionalOnClass(SseEmitter.class)
@ConditionalOnProperty(prefix = "budstikke", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(BudstikkeProperties.class)
public class BudstikkeAutoConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(BudstikkeAutoConfiguration.class);
    /** Not the application's Clock bean: there may be several, and a fixed one would break tokens. */
    private static final Clock CLOCK = Clock.systemUTC();

    @Bean
    @ConditionalOnMissingBean(LiveBus.class)
    @ConditionalOnProperty(prefix = "budstikke", name = "provider", havingValue = "memory", matchIfMissing = true)
    InMemoryBus inMemoryLiveBus() { return new InMemoryBus(); }

    @Bean @ConditionalOnMissingBean
    BridgeMetrics bridgeMetrics(ObjectProvider<MeterRegistry> registry) { return new BridgeMetrics(registry.getIfAvailable()); }

    @Bean @ConditionalOnMissingBean
    LiveSubjectResolver liveSubjectResolver() { return LiveSubjectResolver.principalName(); }

    @Bean(destroyMethod = "close") @ConditionalOnMissingBean
    LiveHub liveHub(LiveBus bus, BudstikkeProperties properties) {
        return LiveHub.builder(bus, secret(properties, bus))
            .clock(CLOCK)
            .tokenTtl(properties.getTokenTtl())
            .catchUpWindow(properties.getCatchUpWindow())
            .clockSkew(properties.getClockSkew())
            .handoverWindow(properties.getCoalesceWindow().plusSeconds(2))
            .maxTokensPerStream(properties.getMaxTokensPerStream())
            .maxTagsPerToken(properties.getMaxTagsPerToken())
            .maxTagsPerStream(properties.getMaxTagsPerStream())
            .build();
    }

    @Bean @ConditionalOnMissingBean
    Live live(LiveHub hub, LiveSubjectResolver subjects, BridgeMetrics metrics) {
        return new Live(hub, subjects, CLOCK, metrics);
    }

    @Bean @ConditionalOnMissingBean
    LiveController liveController(LiveHub hub, LiveSubjectResolver subjects, BudstikkeProperties properties,
                                  BridgeMetrics metrics) {
        return new LiveController(hub, subjects, properties, metrics);
    }

    @Bean
    FilterRegistrationBean<LiveRequestFilter> liveRequestFilter() {
        var registration = new FilterRegistrationBean<>(new LiveRequestFilter(CLOCK));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    static byte[] secret(BudstikkeProperties properties, LiveBus bus) {
        var configured = properties.getSecret();
        if (configured != null && !configured.isBlank()) {
            var bytes = configured.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < TagTokens.MIN_SECRET_BYTES)
                throw new IllegalStateException("budstikke.secret must be at least " + TagTokens.MIN_SECRET_BYTES + " bytes");
            return bytes;
        }
        if (!(bus instanceof InMemoryBus))
            throw new IllegalStateException("budstikke.secret is required when invalidations cross nodes: "
                + "every node must verify tokens the others signed");
        LOG.info("No budstikke.secret configured; using a random per-process secret (single node only)");
        var random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }
}
