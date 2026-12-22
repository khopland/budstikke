package io.github.khopland.budstikke.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.khopland.budstikke.LiveBus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

class RedisBudstikkeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RedisBudstikkeAutoConfiguration.class));

    @Test
    void createsTheRedisBusOnlyWhenExplicitlySelected() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues(
                        "budstikke.provider=redis",
                        "budstikke.redis.channel=test-invalidations",
                        "budstikke.redis.max-message-bytes=256")
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisLiveBus.class).hasSingleBean(LiveBus.class);
                    var properties = context.getBean(RedisBudstikkeProperties.class);
                    assertThat(properties.getChannel()).isEqualTo("test-invalidations");
                    assertThat(properties.getMaxMessageBytes()).isEqualTo(256);
                });
    }

    @Test
    void staysInactiveForTheMemoryDefault() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .run(context -> assertThat(context).doesNotHaveBean(RedisLiveBus.class));
    }

    @Test
    void redisSelectionFailsWhenStringRedisTemplateIsUnavailable() {
        runner.withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasMessageContaining("StringRedisTemplate");
                });
    }

    @Test
    void deliversLocallyEvenWhenRedisIsDown() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var received = new CopyOnWriteArrayList<Set<String>>();
                    bus.subscribe(received::add);

                    bus.publish(Set.of("orders"));

                    assertThat(received).containsExactly(Set.of("orders"));
                });
    }

    @Test
    void dropsInvalidOversizedAndOwnMessagesAndContinues() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis", "budstikke.redis.max-message-bytes=256")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var mapper = JsonMapper.shared();
                    var received = new CopyOnWriteArrayList<Set<String>>();
                    bus.subscribe(received::add);
                    bus.onChannelSubscribed(new byte[0], 1);

                    bus.onMessage(message(new byte[257]), null);
                    assertThat(bus.state()).isEqualTo(RedisLiveBus.State.DEGRADED);
                    bus.onMessage(message(mapper.writeValueAsBytes(new RedisLiveBus.Envelope(" ", List.of("orders"), false))), null);
                    bus.onMessage(message(mapper.writeValueAsBytes(new RedisLiveBus.Envelope("other", List.of("bad tag"), false))), null);
                    assertThat(received).isEmpty();

                    bus.onMessage(message(mapper.writeValueAsBytes(new RedisLiveBus.Envelope("other", List.of("orders"), false))), null);
                    assertThat(received).containsExactly(Set.of("orders"));
                    assertThat(bus.state()).isEqualTo(RedisLiveBus.State.UP);
                });
    }

    @Test
    void reportsHealth() {
        runner.withConfiguration(AutoConfigurations.of(RedisBudstikkeHealthAutoConfiguration.class))
                .withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    var health = context.getBean("budstikkeHealthIndicator", HealthIndicator.class);
                    context.getBean(RedisLiveBus.class).onChannelSubscribed(new byte[0], 1);
                    assertThat(health.health().getStatus().getCode()).isEqualTo("UP");
                    context.getBean(RedisLiveBus.class).onChannelUnsubscribed(new byte[0], 0);
                    assertThat(health.health().getStatus().getCode()).isEqualTo("DEGRADED");
                });
    }

    @Test
    void reportsGapsOnSubscribeAndFromOtherNodes() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var mapper = JsonMapper.shared();
                    var gaps = new java.util.concurrent.atomic.AtomicInteger();
                    var subscription = bus.subscribeGaps(gaps::incrementAndGet);

                    bus.onChannelSubscribed(new byte[0], 1);
                    assertThat(gaps).hasValue(1);
                    bus.onMessage(message(mapper.writeValueAsBytes(new RedisLiveBus.Envelope("other", List.of(), true))), null);
                    assertThat(gaps).hasValue(2);

                    subscription.close();
                    bus.onChannelSubscribed(new byte[0], 1);
                    assertThat(gaps).hasValue(2);
                });
    }

    @Test
    void resendsTagsThatFailedToReachRedis() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var redis = context.getBean(StringRedisTemplate.class);
                    var mapper = JsonMapper.shared();
                    var sent = new CopyOnWriteArrayList<RedisLiveBus.Envelope>();
                    var down = new java.util.concurrent.atomic.AtomicBoolean(true);
                    when(redis.convertAndSend(anyString(), anyString())).thenAnswer(call -> {
                        if (down.get()) throw new IllegalStateException("down");
                        sent.add(mapper.readValue(call.getArgument(1, String.class), RedisLiveBus.Envelope.class));
                        return 1L;
                    });

                    bus.publish(Set.of("a"));
                    bus.publish(Set.of("b"));
                    await(() -> bus.state() == RedisLiveBus.State.DEGRADED);
                    down.set(false); // Retried without another publish or reconnect.

                    await(() -> sent.stream().mapToInt(envelope -> envelope.tags().size()).sum() == 2);
                    assertThat(sent).flatExtracting(RedisLiveBus.Envelope::tags).containsExactlyInAnyOrder("a", "b");
                    assertThat(sent).noneMatch(RedisLiveBus.Envelope::gap);
                });
    }

    @Test
    void tellsEveryNodeToResyncWhenTooManyTagsFailed() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var redis = context.getBean(StringRedisTemplate.class);
                    var mapper = JsonMapper.shared();
                    var sent = new CopyOnWriteArrayList<RedisLiveBus.Envelope>();
                    var down = new java.util.concurrent.atomic.AtomicBoolean(true);
                    when(redis.convertAndSend(anyString(), anyString())).thenAnswer(call -> {
                        if (down.get()) throw new IllegalStateException("down");
                        sent.add(mapper.readValue(call.getArgument(1, String.class), RedisLiveBus.Envelope.class));
                        return 1L;
                    });

                    bus.publish(java.util.stream.IntStream.rangeClosed(0, RedisLiveBus.MAX_UNSENT_TAGS)
                            .mapToObj(i -> "tag:" + i).collect(java.util.stream.Collectors.toSet()));
                    await(() -> bus.state() == RedisLiveBus.State.DEGRADED);
                    down.set(false);
                    bus.onChannelSubscribed(new byte[0], 1);

                    await(() -> !sent.isEmpty());
                    assertThat(sent).singleElement().satisfies(envelope -> {
                        assertThat(envelope.gap()).isTrue();
                        assertThat(envelope.tags()).isEmpty();
                    });
                });
    }

    @Test
    void aStalledRedisNeverBlocksThePublisher() {
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    var bus = context.getBean(RedisLiveBus.class);
                    var redis = context.getBean(StringRedisTemplate.class);
                    var stalled = new java.util.concurrent.CountDownLatch(1);
                    when(redis.convertAndSend(anyString(), anyString())).thenAnswer(call -> { stalled.await(); return 1L; });
                    var received = new CopyOnWriteArrayList<Set<String>>();
                    bus.subscribe(received::add);
                    try {
                        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () -> {
                            bus.publish(Set.of("a"));
                            bus.publish(Set.of("b"));
                        });
                        assertThat(received).containsExactly(Set.of("a"), Set.of("b"));
                    } finally {
                        stalled.countDown();
                    }
                });
    }

    @Test
    void splitsLargeSetsAndSendsWhatIsQueuedBeforeClosing() {
        var sent = new CopyOnWriteArrayList<RedisLiveBus.Envelope>();
        var tags = java.util.stream.IntStream.range(0, 2_000).mapToObj(i -> "tag:" + i)
                .collect(java.util.stream.Collectors.toSet());
        runner.withUserConfiguration(RedisTemplateDependency.class)
                .withPropertyValues("budstikke.provider=redis")
                .run(context -> {
                    when(context.getBean(StringRedisTemplate.class).convertAndSend(anyString(), anyString())).thenAnswer(call -> {
                        var body = call.getArgument(1, String.class);
                        assertThat(body.length()).isLessThan(65_536);
                        sent.add(JsonMapper.shared().readValue(body, RedisLiveBus.Envelope.class));
                        return 1L;
                    });
                    context.getBean(RedisLiveBus.class).publish(tags);
                });
        assertThat(sent).noneMatch(RedisLiveBus.Envelope::gap)
                .flatExtracting(RedisLiveBus.Envelope::tags).containsExactlyInAnyOrderElementsOf(tags);
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(5);
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private static Message message(byte[] body) {
        var message = mock(Message.class);
        when(message.getBody()).thenReturn(body);
        return message;
    }

    @Configuration(proxyBeanMethods = false)
    static class RedisTemplateDependency {
        @Bean
        SimpleMeterRegistry meterRegistry() { return new SimpleMeterRegistry(); }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            StringRedisTemplate template = mock(StringRedisTemplate.class);
            when(template.getConnectionFactory()).thenReturn(mock(RedisConnectionFactory.class));
            return template;
        }
    }
}
