package com.github.khopland.ssequerybridge;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class UpdateEventTest {
    @Test void defensivelyCopiesQueryKeys() {
        var keys = new java.util.ArrayList<>(List.of(QueryKey.of("orders")));
        var event = new UpdateEvent("1", "orders", keys, Instant.EPOCH);
        keys.clear();
        assertThat(event.queryKeys()).hasSize(1);
        assertThatThrownBy(() -> event.queryKeys().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void rejectsInvalidEvents() {
        assertThatIllegalArgumentException().isThrownBy(() ->
            new UpdateEvent("1", " ", List.of(QueryKey.of("orders")), Instant.EPOCH));
        assertThatIllegalArgumentException().isThrownBy(() ->
            new UpdateEvent("1", "orders,customers", List.of(QueryKey.of("orders")), Instant.EPOCH));
        assertThatIllegalArgumentException().isThrownBy(() ->
            new UpdateEvent("1", " orders", List.of(QueryKey.of("orders")), Instant.EPOCH));
    }
}
