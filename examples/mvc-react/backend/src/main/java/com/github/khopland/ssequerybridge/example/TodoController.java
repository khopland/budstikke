package com.github.khopland.ssequerybridge.example;

import com.github.khopland.ssequerybridge.QueryKey;
import com.github.khopland.ssequerybridge.mvc.UpdateNotifier;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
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
    private final CopyOnWriteArrayList<Todo> todos = new CopyOnWriteArrayList<>(List.of(
            new Todo(1, "Open two browser tabs", false),
            new Todo(2, "Toggle a todo in either tab", false),
            new Todo(3, "Watch both query caches refresh", false)));
    private final AtomicLong ids = new AtomicLong(3);
    private final UpdateNotifier updates;

    public TodoController(UpdateNotifier updates) {
        this.updates = updates;
    }

    @GetMapping
    public List<Todo> all() {
        return List.copyOf(todos);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Todo add(@RequestBody CreateTodo request) {
        if (request.title() == null || request.title().isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        var todo = new Todo(ids.incrementAndGet(), request.title().trim(), false);
        todos.add(todo);
        updates.invalidate("todos", QueryKey.of("todos"));
        return todo;
    }

    @PostMapping("/{id}/toggle")
    public Todo toggle(@PathVariable("id") long id) {
        for (int index = 0; index < todos.size(); index++) {
            var current = todos.get(index);
            if (current.id() == id) {
                var updated = new Todo(current.id(), current.title(), !current.completed());
                todos.set(index, updated);
                updates.invalidate("todos", QueryKey.of("todos"));
                return updated;
            }
        }
        throw new TodoNotFoundException(id);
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
