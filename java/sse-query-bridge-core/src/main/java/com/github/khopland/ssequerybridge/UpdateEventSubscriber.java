package com.github.khopland.ssequerybridge;

import java.util.Set;
import java.util.function.Consumer;

public interface UpdateEventSubscriber {
    Subscription subscribe(Set<String> topics, Consumer<UpdateEvent> consumer);

    @FunctionalInterface
    interface Subscription extends AutoCloseable {
        @Override void close();
    }
}
