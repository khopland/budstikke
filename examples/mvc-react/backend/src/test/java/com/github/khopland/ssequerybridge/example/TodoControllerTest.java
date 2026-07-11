package com.github.khopland.ssequerybridge.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import com.github.khopland.ssequerybridge.QueryKey;
import com.github.khopland.ssequerybridge.mvc.UpdateNotifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TodoControllerTest {
    @Mock UpdateNotifier updates;

    @Test
    void mutationPublishesTheTodosInvalidation() {
        var controller = new TodoController(updates);

        var updated = controller.toggle(1);

        assertThat(updated.completed()).isTrue();
        verify(updates).invalidate("todos", QueryKey.of("todos"));
    }
}
