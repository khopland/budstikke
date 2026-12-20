package io.github.khopland.budstikke;

@FunctionalInterface
public interface Subscription extends AutoCloseable {
    @Override
    void close();
}
