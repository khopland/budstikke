package io.github.khopland.ssequerybridge.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import io.github.khopland.ssequerybridge.InvalidationEvent;
import io.github.khopland.ssequerybridge.mvc.UpdateNotifier;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TodoControllerTest {
    @Mock RedisTodoRepository todos;
    @Mock UpdateNotifier updates;

    @Test
    void mutationPublishesTheTodosInvalidation() {
        when(todos.toggle(1)).thenReturn(Optional.of(new TodoController.Todo(1, "Test", true)));
        when(updates.invalidate("todos")).thenReturn(
                new InvalidationEvent(1, "event-1", "todos", Instant.parse("2026-01-01T00:00:00Z")));
        var controller = new TodoController(todos, updates);

        var updated = controller.toggle(1);

        assertThat(updated.completed()).isTrue();
        verify(updates).invalidate("todos");
    }
}
