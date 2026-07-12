package io.github.khopland.ssequerybridge.mvc;

import org.junit.jupiter.api.Test;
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
}
