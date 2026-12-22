package io.github.khopland.budstikke.mvc;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = {LiveEmbeddedServerTest.App.class, LiveEmbeddedServerTest.Wiring.class},
    properties = {"budstikke.heartbeat-interval=50ms", "budstikke.connection-timeout=5s",
        "budstikke.coalesce-window=5ms", "budstikke.clock-skew=0s", "budstikke.max-request-bytes=4096",
        // The application's JSON settings must not leak into the protocol.
        "spring.jackson.property-naming-strategy=UPPER_CAMEL_CASE", "spring.jackson.serialization.indent-output=true"})
class LiveEmbeddedServerTest {
    @EnableAutoConfiguration static class App {}
    @LocalServerPort int port;
    @Autowired LiveController controller;
    final HttpClient http = HttpClient.newHttpClient();

    @RestController
    static class Todos {
        private final Live live;
        Todos(Live live) { this.live = live; }

        @GetMapping("/api/lists/{id}/todos")
        List<String> todos(@PathVariable("id") String id) {
            live.reads("list:" + id);
            return List.of("milk");
        }

        @PostMapping("/api/lists/{id}/todos")
        String add(@PathVariable("id") String id) {
            live.invalidate("list:" + id);
            return "ok";
        }
    }

    @TestConfiguration
    static class Wiring {
        @Bean Todos todos(Live live) { return new Todos(live); }

        @Bean Filter testPrincipalFilter() {
            return (request, response, chain) -> chain.doFilter(new HttpServletRequestWrapper((HttpServletRequest) request) {
                @Override public java.security.Principal getUserPrincipal() {
                    var name = getHeader("X-Test-Principal");
                    return name == null ? null : () -> name;
                }
            }, response);
        }
    }

    @AfterEach void streamsAreCleanedUp() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (controller.streamCount() != 0 && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(controller.streamCount()).as("open streams").isZero();
    }

    @Test
    void queryHeadersSubscribeAndLiveInvalidation() throws Exception {
        var query = send(get("/api/lists/42/todos", "alice"));
        assertThat(query.statusCode()).isEqualTo(200);
        assertThat(query.headers().firstValue("Live-Tags")).hasValue("list:42");
        var token = query.headers().firstValue("Live-Token").orElseThrow();

        try (var stream = open(subscribe("[\"" + token + "\"]", "[]", "alice"))) {
            assertThat(stream.response.statusCode()).isEqualTo(200);
            assertThat(stream.response.headers().firstValue("cache-control").orElse("")).contains("no-store");
            assertThat(stream.nextEvent()).isEqualTo("ready {\"v\":2,\"rejected\":0}");

            var mutation = send(post("/api/lists/42/todos", "alice"));
            assertThat(mutation.headers().firstValue("Live-Invalidated")).hasValue("list:42");
            send(post("/api/lists/43/todos", "alice"));

            assertThat(stream.nextEvent()).isEqualTo("invalidate {\"tags\":[\"list:42\"]}");
            assertThat(stream.sawHeartbeat()).isTrue();
        }
    }

    @Test
    void freshTokensAreCaughtUpOnWritesBeforeTheSubscription() throws Exception {
        var token = send(get("/api/lists/7/todos", "alice")).headers().firstValue("Live-Token").orElseThrow();
        send(post("/api/lists/7/todos", "bob")); // lands before the subscription

        try (var stream = open(subscribe("[]", "[\"" + token + "\"]", "alice"))) {
            assertThat(stream.nextEvent()).isEqualTo("ready {\"v\":2,\"rejected\":0}");
            assertThat(stream.nextEvent()).isEqualTo("invalidate {\"tags\":[\"list:7\"]}");
        }
    }

    @Test
    void freshTokensWithoutLaterWritesAreNotInvalidated() throws Exception {
        send(post("/api/lists/8/todos", "bob")); // before the read
        Thread.sleep(5);
        var token = send(get("/api/lists/8/todos", "alice")).headers().firstValue("Live-Token").orElseThrow();

        try (var stream = open(subscribe("[]", "[\"" + token + "\"]", "alice"))) {
            assertThat(stream.nextEvent()).isEqualTo("ready {\"v\":2,\"rejected\":0}");
            assertThat(stream.events.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    @Test
    void tokensFromAnotherSubjectAreRejectedAndReportedStale() throws Exception {
        var token = send(get("/api/lists/9/todos", "alice")).headers().firstValue("Live-Token").orElseThrow();

        try (var stream = open(subscribe("[\"" + token + "\"]", "[]", "mallory"))) {
            assertThat(stream.nextEvent()).isEqualTo("ready {\"v\":2,\"rejected\":1}");
            assertThat(stream.nextEvent()).isEqualTo("invalidate {\"tags\":[\"list:9\"]}");
            send(post("/api/lists/9/todos", "alice"));
            assertThat(stream.events.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    @Test
    void rejectsMalformedRequests() throws Exception {
        assertThat(send(subscribe("[]", "[]", "alice")).statusCode()).isEqualTo(400);
        assertThat(send(json("{\"v\":1,\"fresh\":[\"x\"]}")).statusCode()).isEqualTo(400);
        assertThat(send(json("not json")).statusCode()).isEqualTo(400);
        assertThat(controller.streamCount()).isZero();
    }

    @Test
    void rejectsOversizedRequestsWithAndWithoutContentLength() throws Exception {
        var body = "{\"v\":2,\"covered\":[],\"fresh\":[\"" + "x".repeat(5_000) + "\"]}";
        assertThat(send(json(body)).statusCode()).isEqualTo(413);

        var chunked = HttpRequest.newBuilder(uri("/budstikke/live")).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofInputStream(() ->
                new java.io.ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))))
            .build();
        assertThat(send(chunked).statusCode()).isEqualTo(413);
        assertThat(controller.streamCount()).isZero();
    }

    private HttpRequest get(String path, String principal) {
        return HttpRequest.newBuilder(uri(path)).header("X-Test-Principal", principal).build();
    }

    private HttpRequest post(String path, String principal) {
        return HttpRequest.newBuilder(uri(path)).header("X-Test-Principal", principal).POST(HttpRequest.BodyPublishers.noBody()).build();
    }

    private HttpRequest subscribe(String covered, String fresh, String principal) {
        return HttpRequest.newBuilder(uri("/budstikke/live"))
            .header("Content-Type", "application/json").header("Accept", "text/event-stream")
            .header("X-Test-Principal", principal)
            .POST(HttpRequest.BodyPublishers.ofString("{\"v\":2,\"covered\":" + covered + ",\"fresh\":" + fresh + "}"))
            .build();
    }

    private HttpRequest json(String body) {
        return HttpRequest.newBuilder(uri("/budstikke/live")).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private URI uri(String path) { return URI.create("http://localhost:" + port + path); }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private Stream open(HttpRequest request) throws Exception {
        return new Stream(http.send(request, HttpResponse.BodyHandlers.ofInputStream()));
    }

    /** Reads SSE frames on a background thread as "name data" strings; heartbeats are counted. */
    static final class Stream implements AutoCloseable {
        final HttpResponse<java.io.InputStream> response;
        final BlockingQueue<String> events = new ArrayBlockingQueue<>(100);
        volatile boolean heartbeat;
        final Thread reader;

        Stream(HttpResponse<java.io.InputStream> response) {
            this.response = response;
            this.reader = Thread.ofVirtual().start(() -> {
                try (var lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String name = null, data = null, line;
                    while ((line = lines.readLine()) != null) {
                        if (line.isEmpty()) {
                            if (name != null) events.add(name + " " + data);
                            name = null; data = null;
                        } else if (line.startsWith(":")) heartbeat = true;
                        else if (line.startsWith("event:")) name = line.substring(6).strip();
                        else if (line.startsWith("data:")) data = line.substring(5).strip();
                    }
                } catch (java.io.IOException closed) { /* stream closed by the test */ }
            });
        }

        String nextEvent() throws InterruptedException {
            var event = events.poll(3, TimeUnit.SECONDS);
            assertThat(event).as("next SSE event").isNotNull();
            return event;
        }

        boolean sawHeartbeat() throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!heartbeat && System.nanoTime() < deadline) Thread.sleep(10);
            return heartbeat;
        }

        @Override public void close() throws Exception {
            response.body().close();
            reader.interrupt();
        }
    }
}
