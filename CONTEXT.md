# SSE Query Bridge

SSE Query Bridge carries best-effort cache-staleness hints from backend changes to browser query mappings while HTTP queries remain the source of truth.

## Language

**Exact-topic subscription**:
A live-delivery interest in one or more explicit, case-sensitive topics. It never represents global or wildcard delivery; an empty topic set is not a subscription.
_Avoid_: Global subscription, wildcard subscription

**Exact-topic fan-out**:
Best-effort delivery of an invalidation event to every active exact-topic subscription that names the event's topic. It provides no wildcard delivery, persistence, or replay.
_Avoid_: Broker, queue

**Invalid protocol event**:
An event whose fields or SSE framing violate the selected protocol version's contract.
_Avoid_: Unsupported event

**Unsupported protocol event**:
A structurally valid event that selects a protocol version the implementation does not understand.
_Avoid_: Invalid event
