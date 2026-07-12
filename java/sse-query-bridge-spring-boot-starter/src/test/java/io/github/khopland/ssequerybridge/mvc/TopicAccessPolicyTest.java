package io.github.khopland.ssequerybridge.mvc;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import java.security.Principal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class TopicAccessPolicyTest {
    @Test void preventsCrossTenantSubscriptionBeforeOpeningConnection() {
        InvalidationSubscriber subscriber = (topics, consumer) -> () -> {};
        TopicAccessPolicy sameTenant = (principal, topics) -> principal != null
            && topics.stream().allMatch(topic -> topic.startsWith("tenant:" + principal.getName() + ":"));
        var controller = new SseUpdateController(subscriber, new SseQueryBridgeProperties(), sameTenant);
        var request = new MockHttpServletRequest("GET", "/sse-query-bridge/events");
        request.setQueryString("topics=tenant:bob:orders");
        Principal alice = () -> "alice";

        assertThatThrownBy(() -> controller.events("tenant:bob:orders", request, alice))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("403 FORBIDDEN")
            .hasMessageNotContaining("tenant:bob:orders");
    }
}
