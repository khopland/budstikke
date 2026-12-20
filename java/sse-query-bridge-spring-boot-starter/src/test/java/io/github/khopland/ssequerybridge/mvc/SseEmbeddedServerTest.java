package io.github.khopland.ssequerybridge.mvc;

import io.github.khopland.ssequerybridge.InvalidationPublisher;
import io.github.khopland.ssequerybridge.InvalidationEvent;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = {SseEmbeddedServerTest.App.class, SseEmbeddedServerTest.Security.class},
    properties = {"sse-query-bridge.heartbeat-interval=20ms", "sse-query-bridge.connection-timeout=5s"})
class SseEmbeddedServerTest {
    /** SSE allows one optional space after the field colon; Spring's framing has used both forms. */
    private static final String READY_DATA = "data: ?\\{\"version\":1\\}";
    @EnableAutoConfiguration static class App {}
    @LocalServerPort int port;
    @Autowired InvalidationPublisher publisher;
    @Autowired SseUpdateController controller;

    @TestConfiguration
    static class Security {
        @Bean TopicAccessPolicy topicAccessPolicy() {
            return (principal, topics) -> principal != null && topics.stream()
                .allMatch(topic -> topic.startsWith("tenant:" + principal.getName() + "/"));
        }

        @Bean Filter testPrincipalFilter() {
            return (request, response, chain) -> chain.doFilter(new HttpServletRequestWrapper((jakarta.servlet.http.HttpServletRequest) request) {
                @Override public java.security.Principal getUserPrincipal() {
                    var name = getHeader("X-Test-Principal");
                    return name == null ? null : () -> name;
                }
            }, response);
        }
    }

    @Test void streamsReadyHeartbeatAndInvalidation() throws Exception {
        var response = HttpClient.newHttpClient().send(
            request("tenant:acme/orders", "acme"),
            HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("cache-control")).hasValueSatisfying(value -> assertThat(value).contains("no-store"));
        publisher.publish(new InvalidationEvent(1, "event-1", "tenant:acme/orders", Instant.EPOCH));

        var text = new StringBuilder();
        try (var reader = new BufferedReader(new InputStreamReader(response.body()))) {
            long deadline = System.nanoTime() + 2_000_000_000L;
            while (System.nanoTime() < deadline && !(text.toString().contains("event:invalidate") && text.toString().contains(":heartbeat"))) {
                text.append(reader.readLine()).append('\n');
            }
        }
        assertThat(text).contains("event:ready", ":heartbeat", "id:event-1", "event:invalidate");
        assertThat(text.toString().lines()).anyMatch(line -> line.matches(READY_DATA));
        awaitConnections(0);
    }

    @Test void rejectsUnauthenticatedAndCrossTenantSubscriptions() throws Exception {
        assertThat(send(request("tenant:acme/orders", null)).statusCode()).isEqualTo(403);
        assertThat(send(request("tenant:other/orders", "acme")).statusCode()).isEqualTo(403);
        assertThat(controller.connectionCount()).isZero();
    }

    @Test void reconnectSendsReadyAgainAndClosedClientsAreCleanedUp() throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = HttpClient.newHttpClient().send(request("tenant:acme/orders", "acme"), HttpResponse.BodyHandlers.ofInputStream());
            try (var reader = new BufferedReader(new InputStreamReader(response.body()))) {
                assertThat(reader.readLine()).isEqualTo("event:ready");
                assertThat(reader.readLine()).matches(READY_DATA);
            }
            awaitConnections(0);
        }
    }

    private HttpRequest request(String topic, String principal) {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/sse-query-bridge/events?topics=" + topic));
        if (principal != null) builder.header("X-Test-Principal", principal);
        return builder.build();
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void awaitConnections(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (controller.connectionCount() != expected && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(controller.connectionCount()).as("active SSE connections").isEqualTo(expected);
    }
}
