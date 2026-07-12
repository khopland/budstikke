package io.github.khopland.ssequerybridge;

@FunctionalInterface
public interface InvalidationPublisher {
    void publish(InvalidationEvent event);
}
