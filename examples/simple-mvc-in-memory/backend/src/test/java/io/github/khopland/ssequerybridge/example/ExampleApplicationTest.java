package io.github.khopland.ssequerybridge.example;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "sse-query-bridge.connection-timeout=1ms")
@AutoConfigureMockMvc
class ExampleApplicationTest {
    @Autowired MockMvc mvc;

    @Test
    void queryTokenOpensALiveStreamInARealMvcContext() throws Exception {
        var token = mvc.perform(get("/api/todos"))
                .andExpect(status().isOk())
                .andExpect(header().string("Live-Tags", "todos"))
                .andReturn().getResponse().getHeader("Live-Token");

        mvc.perform(post("/sse-query-bridge/live").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"v\":2,\"covered\":[],\"fresh\":[\"" + token + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());
    }

    @Test
    void mutationsTellTheCallerWhatTheyInvalidated() throws Exception {
        mvc.perform(post("/api/todos/1/toggle"))
                .andExpect(status().isOk())
                .andExpect(header().string("Live-Invalidated", "todos"));
    }
}
