package io.github.khopland.ssequerybridge;

import java.util.Set;
import java.util.function.Consumer;

@FunctionalInterface
public interface InvalidationSubscriber {
    Subscription subscribe(Set<String> exactTopics, Consumer<InvalidationEvent> consumer);
}
