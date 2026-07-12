package io.github.khopland.ssequerybridge;

@FunctionalInterface
public interface Subscription extends AutoCloseable {
    @Override
    void close();
}
