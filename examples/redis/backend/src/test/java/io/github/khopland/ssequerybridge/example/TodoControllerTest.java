package io.github.khopland.ssequerybridge.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.khopland.ssequerybridge.mvc.Live;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TodoControllerTest {
    @Mock RedisTodoRepository todos;
    @Mock Live live;

    @Test
    void queriesDeclareTheTodosTagAndMutationsInvalidateIt() {
        when(todos.all()).thenReturn(List.of());
        when(todos.toggle(1)).thenReturn(Optional.of(new TodoController.Todo(1, "Test", true)));
        var controller = new TodoController(todos, live);

        controller.all();
        verify(live).reads("todos");

        var updated = controller.toggle(1);
        assertThat(updated.completed()).isTrue();
        verify(live).invalidate("todos");
    }
}
