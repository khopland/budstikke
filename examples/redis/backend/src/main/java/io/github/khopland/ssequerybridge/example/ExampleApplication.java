package io.github.khopland.ssequerybridge.example;

import io.github.khopland.ssequerybridge.LiveBus;
import io.github.khopland.ssequerybridge.Subscription;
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
    Subscription logInvalidations(LiveBus bus) {
        return bus.subscribe(tags -> LOG.info("Received invalidation of {}", tags));
    }
}
