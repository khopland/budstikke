package com.github.khopland.ssequerybridge.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.khopland.ssequerybridge.QueryKey;
import com.github.khopland.ssequerybridge.UpdateEvent;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

class RedisStreamUpdateTransportTest {

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Test
    void appendsInvalidationFieldsAndBoundsTheStream() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        StreamOperations<String, String, String> streams = mock(StreamOperations.class);
        when(redis.<String, String>opsForStream()).thenReturn(streams);
        when(streams.add(any(MapRecord.class))).thenReturn(RecordId.of("42-0"));
        RedisStreamSettings settings = new RedisStreamSettings(
                "updates", 25, java.time.Duration.ofSeconds(1), 10);
        RedisStreamUpdateTransport transport = new RedisStreamUpdateTransport(
                redis, new ObjectMapper(), settings);

        transport.publish(new UpdateEvent(
                "local-id",
                "orders",
                List.of(new QueryKey(List.of("orders", 7))),
                Instant.parse("2026-01-02T03:04:05Z")));

        ArgumentCaptor<MapRecord<String, String, String>> record = ArgumentCaptor.forClass(MapRecord.class);
        verify(streams).add(record.capture());
        assertEquals("updates", record.getValue().getStream());
        assertEquals("orders", record.getValue().getValue().get("topic"));
        assertEquals("2026-01-02T03:04:05Z", record.getValue().getValue().get("occurredAt"));
        assertEquals("[{\"segments\":[\"orders\",7]}]", record.getValue().getValue().get("queryKeys"));
        verify(streams).trim("updates", 25, true);
    }
}
