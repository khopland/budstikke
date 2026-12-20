# Custom buses

A bus carries invalidated tags between nodes. Everything else (tokens, catch-up, streams) is
handled by `LiveHub`, so a bus is small. Implement one interface from `sse-query-bridge-core`:

```java
public interface LiveBus {
    void publish(Set<String> tags);
    Subscription subscribe(Consumer<Set<String>> listener);
}
```

The [Redis bus](../java/sse-query-bridge-redis/src/main/java/io/github/khopland/ssequerybridge/redis/RedisLiveBus.java)
is the reference implementation.

## Required behavior

- **Broadcast.** Every subscriber on every node receives every published set. Never load-balance a
  message to one node.
- **Local first.** Deliver to local subscribers before sending to the broker, so a single node keeps
  working while the broker is down. `InMemoryBus` does the local part for you.
- **No echoes.** Tag broker messages with a node id and ignore your own when the broker sends them
  back; otherwise local subscribers receive everything twice.
- **Best effort.** Losing or duplicating a set is allowed. Delivering a set before it was published
  is not. Do not add acknowledgements or replay: old invalidations replayed after downtime are
  harmless but pointless, because clients that reconnect are caught up or refetch.
- **Robust listener.** Drop and report malformed or oversized messages without stopping the
  consumer. Validate tags with `Tags.isValid`.

## Choose broker semantics

| Broker | Use | Avoid |
| --- | --- | --- |
| Postgres | `LISTEN`/`NOTIFY` on one channel, with `NOTIFY` sent after commit on its own connection | `NOTIFY` inside the writing transaction on a busy database: it takes a global lock at commit |
| JMS | A non-durable topic subscription per node | A queue or shared subscription |
| Kafka | A unique consumer group per node starting at `latest` | One shared group, which load-balances records |

## Shape

```java
final class BrokerBus implements LiveBus, AutoCloseable {
    private final String nodeId = UUID.randomUUID().toString();
    private final InMemoryBus local = new InMemoryBus();

    BrokerBus() { startConsumer(this::receive); }

    @Override public void publish(Set<String> tags) {
        local.publish(tags);                         // local delivery survives broker failure
        try { send(new Envelope(nodeId, List.copyOf(tags))); }
        catch (RuntimeException failure) { report(failure); }
    }

    @Override public Subscription subscribe(Consumer<Set<String>> listener) {
        return local.subscribe(listener);
    }

    private void receive(byte[] payload) {
        try {
            var envelope = decodeBounded(payload);   // reject oversized input before parsing
            if (!nodeId.equals(envelope.source()) && envelope.tags().stream().allMatch(Tags::isValid))
                local.publish(Set.copyOf(envelope.tags()));
        } catch (RuntimeException failure) { report(failure); }
    }

    @Override public void close() { stopConsumer(); }

    private record Envelope(String source, List<String> tags) {}
}
```

## Register with Spring Boot

Declare the bus as a bean; the starter backs off from its in-memory bus when a `LiveBus` bean exists:

```java
@Bean(destroyMethod = "close")
BrokerBus brokerBus() { return new BrokerBus(); }
```

A custom bus means more than one node, so the starter then requires `sse-query-bridge.secret`
(at least 32 bytes, the same on every node). Do not set `sse-query-bridge.provider` to a custom
name; it selects only the buses shipped here (`memory`, `redis`).

## Tests that prove a bus

1. Two bus instances exchange one set, and each delivers it exactly once.
2. The publishing node delivers locally during a broker outage, and cross-node delivery recovers.
3. Malformed, oversized and invalid-tag messages are dropped without stopping later delivery.
4. A closed subscription receives nothing more; closing the bus releases broker resources.
