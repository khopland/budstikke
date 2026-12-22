package io.github.khopland.budstikke.mvc;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

class LiveShutdownTest {
    @Test
    void openStreamsDoNotHoldUpAGracefulShutdown() throws Exception {
        var context = new SpringApplicationBuilder(LiveEmbeddedServerTest.App.class)
            .run("--server.port=0", "--server.shutdown=graceful", "--spring.lifecycle.timeout-per-shutdown-phase=20s");
        var port = context.getEnvironment().getProperty("local.server.port");
        var stream = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/budstikke/live"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"v\":2,\"fresh\":[\"any\"]}")).build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(stream.statusCode()).isEqualTo(200);

        long startedAt = System.nanoTime();
        context.close();

        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(5));
        assertThat(new String(stream.body().readAllBytes())).as("ended cleanly").startsWith("event:ready");
    }
}
