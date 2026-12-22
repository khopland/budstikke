package io.github.khopland.budstikke.mvc;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Heartbeats are too rare here to notice a closed connection, so only the limit itself can. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, classes = LiveEmbeddedServerTest.App.class,
    properties = {"budstikke.heartbeat-interval=1h", "budstikke.max-connections=3"})
class LiveConnectionLimitTest {
    @LocalServerPort int port;
    @Autowired LiveController controller;
    final HttpClient http = HttpClient.newHttpClient();

    @Test
    void aFullNodeRefusesStreamsButSoonFreesTheOnesThatAreGone() throws Exception {
        var staying = open();
        var leaving = new InputStream[] {open().body(), open().body()};
        assertThat(open().statusCode()).isEqualTo(503);
        assertThat(controller.streamCount()).isEqualTo(3);

        for (var body : leaving) body.close();
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        int status;
        while ((status = open().statusCode()) == 503 && System.nanoTime() < deadline) Thread.sleep(100);

        assertThat(status).isEqualTo(200);
        assertThat(controller.streamCount()).isLessThanOrEqualTo(3);
        assertThat(staying.body().readNBytes(12)).asString().isEqualTo("event:ready\n");
    }

    private HttpResponse<InputStream> open() throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/budstikke/live"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"v\":2,\"fresh\":[\"any\"]}")).build(), HttpResponse.BodyHandlers.ofInputStream());
    }
}
