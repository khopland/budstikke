package com.github.khopland.ssequerybridge.mvc;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class SseUpdateControllerTest {
    @Test void parsesDistinctExactTopics() {
        assertThat(SseUpdateController.parseTopics(" orders,customers,orders ", 2))
            .containsExactlyInAnyOrder("orders", "customers");
    }

    @Test void rejectsTooManyTopics() {
        assertThatThrownBy(() -> SseUpdateController.parseTopics("a,b,c", 2))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("At most 2 topics");
    }

    @Test void rejectsBlankTopicNames() {
        assertThatThrownBy(() -> SseUpdateController.parseTopics("orders,,customers", 3))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("blank names");
    }
}
