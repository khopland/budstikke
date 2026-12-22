# Budstikke

Budstikke makes HTTP queries live: responses report the tags they read, browsers subscribe to those tags, and invalidated tags make the queries that read them refetch. HTTP stays the source of truth.

## Language

**Tag**:
An exact, case-sensitive name for something a query read, such as `list:42`. Chosen by the server.
_Avoid_: Topic, query key

**Token**:
A signed proof that a subject ran a query that read certain tags at a known time. The only way to subscribe to a tag.
_Avoid_: Subscription key, ticket

**Fresh token**:
A token no ready stream has covered yet. The server catches it up from its read time.

**Covered token**:
A token moved from a stream that stays ready until its replacement is. Only the handover window is caught up.

**Handover window**:
The last moments before a stream opens, whose invalidations its predecessor may never deliver.

**Catch-up**:
Reporting, when a stream opens, the invalidations its fresh tokens missed since their read time, or all their tags when the node cannot know.
_Avoid_: Replay, resync

**Horizon**:
The earliest moment a node can vouch for in catch-up: the later of its start and the oldest invalidation it has forgotten.

**Bus**:
The broadcast channel that gives every node every invalidation. Best effort, never load-balanced.
_Avoid_: Queue, broker
