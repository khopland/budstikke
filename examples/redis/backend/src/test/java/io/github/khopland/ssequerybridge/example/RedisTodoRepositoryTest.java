package io.github.khopland.ssequerybridge.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
class RedisTodoRepositoryTest {
    @Mock StringRedisTemplate redis;
    @Mock HashOperations<String, Object, Object> hashes;
    @Mock SetOperations<String, String> sets;

    @Test
    void readsSharedTodosInIdOrder() {
        when(redis.opsForHash()).thenReturn(hashes);
        when(redis.opsForSet()).thenReturn(sets);
        when(hashes.entries("sse-query-bridge-example:todos"))
                .thenReturn(Map.of("2", "Second", "1", "First"));
        when(sets.members("sse-query-bridge-example:completed-todos")).thenReturn(Set.of("2"));

        assertThat(new RedisTodoRepository(redis).all()).containsExactly(
                new TodoController.Todo(1, "First", false),
                new TodoController.Todo(2, "Second", true));
    }
}
