package io.github.khopland.ssequerybridge.example;

import jakarta.annotation.PostConstruct;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RedisTodoRepository {
    private static final String IDS = "sse-query-bridge-example:todo-ids";
    private static final String TODOS = "sse-query-bridge-example:todos";
    private static final String COMPLETED = "sse-query-bridge-example:completed-todos";
    private final StringRedisTemplate redis;

    public RedisTodoRepository(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @PostConstruct
    void seed() {
        redis.opsForValue().setIfAbsent(IDS, "3");
        redis.opsForHash().putIfAbsent(TODOS, "1", "Switch between server 1 and server 2");
        redis.opsForHash().putIfAbsent(TODOS, "2", "Open the browser console");
        redis.opsForHash().putIfAbsent(TODOS, "3", "Watch both servers log the invalidation");
    }

    public List<TodoController.Todo> all() {
        Set<String> completed = redis.opsForSet().members(COMPLETED);
        if (completed == null) completed = Set.of();
        var completedIds = completed;
        return redis.opsForHash().entries(TODOS).entrySet().stream()
                .map(entry -> new TodoController.Todo(
                        Long.parseLong(entry.getKey().toString()),
                        entry.getValue().toString(),
                        completedIds.contains(entry.getKey().toString())))
                .sorted(Comparator.comparingLong(TodoController.Todo::id))
                .toList();
    }

    public TodoController.Todo add(String title) {
        Long id = redis.opsForValue().increment(IDS);
        if (id == null) throw new IllegalStateException("Redis did not create a todo id");
        redis.opsForHash().put(TODOS, id.toString(), title);
        return new TodoController.Todo(id, title, false);
    }

    public Optional<TodoController.Todo> toggle(long id) {
        String key = Long.toString(id);
        Object value = redis.opsForHash().get(TODOS, key);
        if (value == null) return Optional.empty();
        boolean completed = !Boolean.TRUE.equals(redis.opsForSet().isMember(COMPLETED, key));
        if (completed) redis.opsForSet().add(COMPLETED, key);
        else redis.opsForSet().remove(COMPLETED, key);
        return Optional.of(new TodoController.Todo(id, value.toString(), completed));
    }
}
