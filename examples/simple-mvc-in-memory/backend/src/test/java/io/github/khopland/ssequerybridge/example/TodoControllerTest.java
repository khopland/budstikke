package io.github.khopland.ssequerybridge.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import io.github.khopland.ssequerybridge.mvc.Live;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TodoControllerTest {
    @Mock Live live;

    @Test
    void queriesDeclareTheTodosTagAndMutationsInvalidateIt() {
        var controller = new TodoController(live);

        controller.all();
        verify(live).reads("todos");

        var updated = controller.toggle(1);
        assertThat(updated.completed()).isTrue();
        verify(live).invalidate("todos");
    }
}
