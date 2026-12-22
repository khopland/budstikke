package io.github.khopland.budstikke.loadtest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Every phase, small and against one in-memory node, so the load test itself keeps working. */
@SpringBootTest(classes = LoadServer.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"budstikke.max-connections=80", "budstikke.heartbeat-interval=500ms"})
class LoadTestSmokeTest {
    @LocalServerPort int port;

    @Test
    void everyPhasePasses() throws Exception {
        var options = Options.parse("--url=http://localhost:" + port, "--tabs=50", "--tags=20", "--steady=3", "--cap=80");
        assertThat(new LoadClient(options).run()).isTrue();
    }
}
