package io.github.khopland.ssequerybridge.example;

import io.github.khopland.ssequerybridge.InvalidationSubscriber;
import io.github.khopland.ssequerybridge.Subscription;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ExampleApplication {
    private static final Logger LOG = LoggerFactory.getLogger(ExampleApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(ExampleApplication.class, args);
    }

    @Bean(destroyMethod = "close")
    Subscription logInvalidations(InvalidationSubscriber subscriber) {
        return subscriber.subscribe(Set.of("todos"), event ->
                LOG.info("Received '{}' invalidation {}", event.topic(), event.id()));
    }
}
