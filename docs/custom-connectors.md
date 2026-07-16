# Building a transport connector

A connector carries invalidation events between application instances. The browser-facing SSE
protocol does not change: the Spring MVC starter still turns received `InvalidationEvent` values
into SSE events.

Use the two transport-neutral interfaces from `sse-query-bridge-core`:

```java
public interface InvalidationPublisher {
    void publish(InvalidationEvent event);
}

public interface InvalidationSubscriber {
    Subscription subscribe(Set<String> exactTopics, Consumer<InvalidationEvent> consumer);
}
```

The existing [Redis transport](../java/sse-query-bridge-redis/src/main/java/io/github/khopland/ssequerybridge/redis/RedisPubSubTransport.java)
is the reference implementation.

## Required behavior

A connector must preserve the version 1 delivery contract:

- Delivery is best effort. Duplicate and out-of-order events are allowed.
- While connected to a healthy broker, every running application instance receives every published
  event. Do not load-balance one event to only one instance.
- Only exact topic subscriptions are supported. Reuse `ExactTopicFanout` for process-local
  filtering instead of implementing matching again.
- Deliver locally before sending to the broker. Local SSE clients should still be notified if the
  broker is unavailable.
- Add a source instance ID to the broker envelope and ignore messages from that source when the
  broker sends them back. This prevents duplicate local delivery.
- A closed `Subscription` receives no more events. Closing the connector stops its broker consumer
  and closes all local subscriptions.
- Malformed, oversized, or unsupported-version messages are dropped and reported; they must not
  stop the broker listener.
- Subscriber callback failures are isolated. `ExactTopicFanout` already closes only the failing
  subscription and reports the failure through its constructor callback.

Do not add acknowledgements, replay, or exactly-once behavior to the public contract. HTTP remains
the source of truth, and browser reconnection plus the `ready` event repairs uncertainty.

## Choose broker semantics

| Broker | Use | Avoid | Important configuration |
| --- | --- | --- | --- |
| JMS | A non-durable topic subscription for each application instance | A queue or shared subscription, which sends an event to only one instance | Prefer non-persistent messages or a short TTL so old invalidations are not replayed |
| Kafka | Every application instance consuming every partition independently | One shared consumer group for all instances, which load-balances records | Use a unique group per instance with `auto.offset.reset=latest`, or explicitly seek every assigned partition to its end on startup |

Kafka is a durable log, but this bridge uses it as a live broadcast channel. A stable consumer group
that resumes old offsets after downtime changes the bridge into a replay system and is therefore not
a version 1 connector. If ephemeral group IDs are used, configure broker-side cleanup for abandoned
groups.

## Minimal implementation

For an application-specific connector, add one class to the application and expose it as a Spring
bean. A separate library or starter is only needed when the connector will be reused.

The transport normally has this shape (broker-specific calls are intentionally placeholders):

```java
final class BrokerTransport
        implements InvalidationPublisher, InvalidationSubscriber, AutoCloseable {
    private final String source = UUID.randomUUID().toString();
    private final ExactTopicFanout fanout = new ExactTopicFanout(this::subscriberFailed);
    private final AtomicBoolean closed = new AtomicBoolean();

    BrokerTransport() {
        startBrokerConsumer(this::receive);
    }

    @Override
    public void publish(InvalidationEvent event) {
        Objects.requireNonNull(event, "event");
        ensureOpen();
        fanout.publish(event);                 // local delivery survives broker failure
        try {
            sendToBroker(new Envelope(source, event));
        } catch (RuntimeException failure) {
            brokerFailed(failure);             // report; do not undo local delivery
        }
    }

    @Override
    public Subscription subscribe(
            Set<String> exactTopics,
            Consumer<InvalidationEvent> consumer) {
        ensureOpen();
        return fanout.subscribe(exactTopics, consumer);
    }

    private void receive(byte[] payload) {
        try {
            Envelope envelope = decodeAndValidate(payload);
            if (!source.equals(envelope.source())) fanout.publish(envelope.event());
        } catch (RuntimeException failure) {
            brokerFailed(failure);             // keep the listener alive
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            stopBrokerConsumer();
            fanout.close();
        }
    }

    private void ensureOpen() {
        if (closed.get()) throw new IllegalStateException("Connector is closed");
    }

    private record Envelope(String source, InvalidationEvent event) {}
}
```

Keep the broker envelope private to the connector. At minimum it contains a non-blank source ID and
the complete `InvalidationEvent`. Decode with bounded input size; constructing
`InvalidationEvent` applies the canonical version, ID, topic, and timestamp validation.

The broker client decides whether sending is synchronous or asynchronous. For an asynchronous
client, attach a failure callback and expose failures through logs and metrics. Do not wait for the
broker before local delivery.

## Register with Spring Boot

The shortest application-local registration is a bean that implements both interfaces:

```java
@Configuration(proxyBeanMethods = false)
class BridgeConnectorConfiguration {
    @Bean(destroyMethod = "close")
    BrokerTransport brokerTransport(/* broker client and configuration */) {
        return new BrokerTransport(/* ... */);
    }
}
```

The MVC starter backs off when application beans implement `InvalidationPublisher` and
`InvalidationSubscriber`. The same object should implement both so publishing and subscribing share
one broker consumer, source ID, and local fan-out.

`sse-query-bridge.provider` selects a provider shipped by this project (`memory` or `redis`). Do not
set it to `jms`, `kafka`, or another custom name. Enable a reusable connector with its own property,
for example `acme.sse-query-bridge.kafka.enabled=true`.

A reusable connector can provide auto-configuration:

```java
@AutoConfiguration(before = SseQueryBridgeAutoConfiguration.class)
@ConditionalOnClass(/* broker client class */)
@ConditionalOnProperty(
        prefix = "acme.sse-query-bridge.kafka",
        name = "enabled",
        havingValue = "true")
@EnableConfigurationProperties(KafkaBridgeProperties.class)
public class KafkaBridgeAutoConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean({InvalidationPublisher.class, InvalidationSubscriber.class})
    KafkaTransport kafkaTransport(/* clients and properties */) {
        return new KafkaTransport(/* ... */);
    }
}
```

Also add the fully qualified auto-configuration class name to:

```text
src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
```

Keep broker dependencies in the connector module. Its Maven module needs
`sse-query-bridge-core`, the broker client, `spring-boot-autoconfigure`, and optionally the Spring
Boot configuration processor and Micrometer. It needs the MVC starter only if the auto-configuration
uses `SseQueryBridgeAutoConfiguration.class` in `before`; `beforeName` can avoid that dependency.

## Tests that prove the connector

Use the narrowest unit and broker-backed integration tests that cover:

1. Auto-configuration activates only when explicitly enabled and backs off for application-defined
   publisher/subscriber beans.
2. Two connector instances exchange one valid invalidation.
3. A subscriber for another exact topic does not receive it.
4. The publishing instance delivers locally exactly once, including during a broker outage.
5. A malformed or unsupported event is dropped without stopping later valid delivery.
6. Closing a subscription and closing the connector stop delivery and release broker resources.
7. Broker send/receive failures and subscriber failures are observable in logs or metrics.

For JMS, the two test instances must each receive the same topic message. For Kafka, give the two
test instances different consumer groups and verify both receive it; this catches accidental
load-balancing, the most serious configuration error for this bridge.

Run the Java checks from the repository root:

```bash
./mvnw -f java/pom.xml test
```
