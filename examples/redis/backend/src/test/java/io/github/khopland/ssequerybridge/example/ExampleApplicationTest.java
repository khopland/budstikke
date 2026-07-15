package io.github.khopland.ssequerybridge.example;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
        "sse-query-bridge.connection-timeout=1ms",
        "sse-query-bridge.provider=memory"
})
@AutoConfigureMockMvc
class ExampleApplicationTest {
    @Autowired MockMvc mvc;
    @MockitoBean RedisTodoRepository todos;

    @Test
    void sseEndpointBindsTheTopicsParameterInARealMvcContext() throws Exception {
        mvc.perform(get("/sse-query-bridge/events").queryParam("topics", "todos"))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());
    }
}
