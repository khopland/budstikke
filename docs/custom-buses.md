# Custom buses

A bus carries invalidated tags between nodes. Everything else (tokens, catch-up, streams) is
handled by `LiveHub`, so a bus is small. Implement one interface from `budstikke-core`:

```java
public interface LiveBus {
    void publish(Set<String> tags);
    Subscription subscribe(Consumer<Set<String>> listener);
    default Subscription subscribeGaps(Runnable listener) { return () -> {}; }  // optional
}
```

Redis and Postgres need no custom bus: see [multiple nodes](operations.md#multiple-nodes). The
[Redis bus](../java/budstikke-redis/src/main/java/io/github/khopland/budstikke/redis/RedisLiveBus.java)
is the reference implementation.

## Required behavior

- **Broadcast.** Every subscriber on every node receives every published set. Never load-balance a
  message to one node.
- **Local first.** Deliver to local subscribers before sending to the broker, so a single node keeps
  working while the broker is down. `InMemoryBus` does the local part for you.
- **Never block the writer.** `publish` runs on the request thread, right after its commit. Hand
  the message to an asynchronous producer or a sender thread, so a stalled broker does not stall
  writes.
- **Never take a connection from the application's pool in `publish`.** Spring runs after-commit work
  before it gives the transaction's connection back. When enough writes arrive at once, each holds one
  connection and waits for a second, and the whole pool is stuck until it times out.
- **No echoes.** Tag broker messages with a node id and ignore your own when the broker sends them
  back; otherwise local subscribers receive everything twice.
- **Best effort.** Losing or duplicating a set is allowed. Delivering a set before it was published
  is not. Do not add acknowledgements or replay: old invalidations replayed after downtime are
  harmless but pointless, because clients that reconnect are caught up or refetch.
- **Report gaps.** If the bus can tell it may have missed sets, such as after a reconnect or when
  a consumer fell behind and skipped records, implement `subscribeGaps` and call the listeners.
  `LiveHub` then treats every subscribed tag as stale. Reporting a gap too often costs refetches;
  never reporting one leaves stale data until the next refetch.
- **Robust listener.** Drop and report malformed or oversized messages without stopping the
  consumer. Validate tags with `Tags.isValid`.

## Choose broker semantics

| Broker | Use | Avoid |
| --- | --- | --- |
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
        try { sendAsync(new Envelope(nodeId, List.copyOf(tags))); }  // must not wait for the broker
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

A custom bus means more than one node, so the starter then requires `budstikke.secret`
(at least 32 bytes, the same on every node). Do not set `budstikke.provider` to a custom
name; it selects only the buses shipped here (`memory`, `redis`, `postgres`).

## Tests that prove a bus

1. Two bus instances exchange one set, and each delivers it exactly once.
2. The publishing node delivers locally during a broker outage, and cross-node delivery recovers.
   If the bus reports gaps, a reconnect reports one.
3. Malformed, oversized and invalid-tag messages are dropped without stopping later delivery.
4. A closed subscription receives nothing more; closing the bus releases broker resources.
