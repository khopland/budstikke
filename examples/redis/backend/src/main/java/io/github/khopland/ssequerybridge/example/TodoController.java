package io.github.khopland.ssequerybridge.example;

import io.github.khopland.ssequerybridge.mvc.Live;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/todos")
public class TodoController {
    private static final Logger LOG = LoggerFactory.getLogger(TodoController.class);
    private final RedisTodoRepository todos;
    private final Live live;

    public TodoController(RedisTodoRepository todos, Live live) {
        this.todos = todos;
        this.live = live;
    }

    @GetMapping
    public List<Todo> all() {
        live.reads("todos");
        var result = todos.all();
        LOG.info("Served {} todos", result.size());
        return result;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Todo add(@RequestBody CreateTodo request) {
        if (request.title() == null || request.title().isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        var todo = todos.add(request.title().trim());
        live.invalidate("todos");
        LOG.info("Added todo {} and invalidated 'todos' on every instance", todo.id());
        return todo;
    }

    @PostMapping("/{id}/toggle")
    public Todo toggle(@PathVariable("id") long id) {
        var todo = todos.toggle(id).orElseThrow(() -> new TodoNotFoundException(id));
        live.invalidate("todos");
        LOG.info("Toggled todo {} and invalidated 'todos' on every instance", id);
        return todo;
    }

    public record Todo(long id, String title, boolean completed) { }
    public record CreateTodo(String title) { }

    @ResponseStatus(HttpStatus.NOT_FOUND)
    private static final class TodoNotFoundException extends RuntimeException {
        private TodoNotFoundException(long id) {
            super("Todo " + id + " was not found");
        }
    }
}
