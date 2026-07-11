package io.github.khopland.ssequerybridge;

@FunctionalInterface
public interface UpdateEventPublisher {
    void publish(UpdateEvent event);
}
