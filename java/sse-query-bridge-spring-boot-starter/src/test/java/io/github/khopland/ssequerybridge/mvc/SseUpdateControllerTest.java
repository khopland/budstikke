package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.ExactTopicFanout;
import io.github.khopland.ssequerybridge.InvalidationEvent;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class SseUpdateControllerTest {
    @Test void parsesDistinctExactTopics() {
        assertThat(SseUpdateController.parseTopics(" orders,customers,orders ", 2)).containsExactlyInAnyOrder("orders", "customers");
    }
    @Test void rejectsMissingInvalidAndExcessTopics() {
        assertThatThrownBy(() -> SseUpdateController.parseTopics("", 2)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("required");
        assertThatThrownBy(() -> SseUpdateController.parseTopics("orders,not valid", 2)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("Invalid");
        assertThatThrownBy(() -> SseUpdateController.parseTopics("a,b,c", 2)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("At most 2");
    }

    @Test void cleansUpWhenSubscriptionStartupFails() {
        var controller = new SseUpdateController(
                (topics, consumer) -> { throw new IllegalStateException("subscriber unavailable"); },
                new SseQueryBridgeProperties(), (principal, topics) -> true);

        assertThatThrownBy(() -> controller.events("orders", request(), null))
                .isInstanceOf(IllegalStateException.class).hasMessage("subscriber unavailable");
        assertThat(controller.connectionCount()).isZero();
        controller.shutdown();
    }

    @Test void admitsAtMostTheConfiguredNumberOfConcurrentConnections() throws InterruptedException {
        var properties = new SseQueryBridgeProperties();
        properties.setMaxConnections(1);
        var controller = new SseUpdateController(
                (topics, consumer) -> () -> {}, properties, (principal, topics) -> true);
        var start = new CountDownLatch(1);
        var accepted = new AtomicInteger();
        var rejected = new AtomicInteger();
        var threads = java.util.stream.IntStream.range(0, 16).mapToObj(ignored -> Thread.ofVirtual().start(() -> {
            try {
                start.await();
                controller.events("orders", request(), null);
                accepted.incrementAndGet();
            } catch (ResponseStatusException failure) {
                if (failure.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE) rejected.incrementAndGet();
                else throw failure;
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
            }
        })).toList();

        start.countDown();
        for (var thread : threads) thread.join();
        assertThat(accepted).hasValue(1);
        assertThat(rejected).hasValue(15);
        assertThat(controller.connectionCount()).isOne();
        controller.shutdown();
        assertThat(controller.connectionCount()).isZero();
    }

    @Test void enforcesTheSerializedUtf8EventSize() {
        var properties = new SseQueryBridgeProperties();
        properties.setMaxEventBytes(250);
        try (var fanout = new ExactTopicFanout(failure -> {})) {
            var controller = new SseUpdateController(fanout, properties, (principal, topics) -> true);
            controller.events("orders", request(), null);

            fanout.publish(new InvalidationEvent(1, "🙂".repeat(60), "orders", Instant.EPOCH));

            assertThat(controller.connectionCount()).isZero();
            controller.shutdown();
        }
    }

    private static MockHttpServletRequest request() {
        var request = new MockHttpServletRequest("GET", "/sse-query-bridge/events");
        request.setQueryString("topics=orders");
        return request;
    }
}
