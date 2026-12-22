# Budstikke protocol v2

Version 2 makes HTTP queries live. A query response says which **tags** it read; the browser
subscribes to those tags; a write invalidates tags; every query that read an invalidated tag is
refetched. The server never sends data, only "these tags may be stale". HTTP queries stay the source
of truth.

Version 2 replaces version 1. Nothing is carried over: frontends no longer map topics to query keys
by hand, and the server decides what each query depends on.

## Overview

```text
GET  /api/lists/42/todos            → 200
                                      Live-Tags: list:42
                                      Live-Token: <signed token>
POST /budstikke/live         ← {"v":2,"covered":[],"fresh":["<signed token>"]}
                                    → event: ready
POST /api/lists/42/todos            → 201, Live-Invalidated: list:42
                                      (published to every node after the transaction commits)
SSE                                 → event: invalidate  {"tags":["list:42"]}
browser                               refetches every query whose token named list:42
```

## Tags

- Grammar: `[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}`. Matching is exact and case-sensitive.
- A tag names something a query read, such as `list:42` or `tenant:acme/orders`. It is not a
  frontend query key.
- Tags must not contain PII, secrets or user-supplied free text. They appear in response headers and
  in the token payload, which is readable by the client.

## Query responses

A response whose handler read live data carries two headers:

| Header | Value |
| --- | --- |
| `Live-Tags` | The tags the response read, separated by single spaces, sorted, without duplicates. |
| `Live-Token` | A signed token for exactly those tags. See [Tokens](#tokens). |

Clients use `Live-Tags` to index queries by tag and send `Live-Token` when subscribing. They must
treat the token as opaque.

A token is bound to one subject, so these responses must not be stored by shared caches. Send
`Cache-Control: private` or `no-store` on them. A token served to the wrong user is rejected when
it subscribes, so the query never becomes live.

## Mutation responses

A response whose handler invalidated tags carries:

| Header | Value |
| --- | --- |
| `Live-Invalidated` | The invalidated tags, separated by single spaces, sorted, without duplicates. |

The client that made the request invalidates those tags at once, without waiting for the stream.
The header is a hint: it is set when the handler asks for the invalidation, so a transaction that
later rolls back leaves a header for an invalidation that never happens. The only cost is an extra
refetch.

## Tokens

A token proves that the caller ran a query that read its tags, as the current subject, at a known
time. The server signs it, so subscribing needs no separate authorization policy: you can subscribe
to a tag exactly when a query you were allowed to run told you about it.

```text
token   = base64url(payload) "." base64url(mac)
payload = "2" "|" readAtMillis "|" expiresAtMillis "|" tag *( " " tag )
mac     = HMAC-SHA256(secret, payload-bytes || 0x00 || subject-utf8)
```

- `base64url` is unpadded (RFC 4648 §5).
- `readAtMillis` is when the request that read the tags **started**, in epoch milliseconds. It must
  not be later than the moment the query read its data, so request start is used rather than the
  moment the header is written.
- `expiresAtMillis` is `readAtMillis` plus the token lifetime (12 hours by default).
- The subject is bound into the MAC but not stored in the payload. For a servlet application it is
  the authenticated principal's name, or the empty string for anonymous requests.
- Every node that serves queries or streams must share the secret.

A token is **valid** for a subscribe request when its MAC matches for the subscribing subject, its
version is `2`, it has not expired, and every tag matches the grammar.

## Subscribing

```text
POST {endpoint}                       default endpoint: /budstikke/live
Content-Type: application/json
Accept: text/event-stream

{"v":2,"covered":["<token>", ...],"fresh":["<token>", ...]}
```

- `fresh` holds tokens no stream has covered yet: the server must catch them up (see below).
- `covered` holds tokens the client is moving from a stream that is still open and ready. The client
  promises that stream stays open until this one is ready, so only the last moments need catch-up.
- At least one token is required. Limits (configurable): 256 tokens per request, 64 tags per token,
  1024 distinct tags per stream.
- The request uses a JSON body, so a cross-site page cannot send it without a CORS preflight.
  Applications that enforce CSRF tokens on every POST must either exempt this endpoint or have the
  client send the CSRF header (the browser client accepts extra headers).

Responses:

| Status | When |
| --- | --- |
| `200 text/event-stream` | The stream opened. |
| `400` | The body is malformed, has no tokens, or exceeds a limit. |
| `413` | The body is larger than the server accepts. |
| `503` | The node has reached its connection limit or is shutting down. |

Invalid tokens never fail the request. Their tags are reported as invalidated so the client
refetches the queries that hold them, which gives it fresh tokens. A token can turn invalid for
ordinary reasons: it expired, the user signed in as someone else, or the secret was rotated.

## Catch-up

A write can commit after a query read its data but before the subscription for that query is live.
Without help, that invalidation would be lost. Catch-up closes this gap.

Every node remembers, for each tag, the last time it received an invalidation for it, for a
**catch-up window** (60 seconds by default). Its **horizon** is the earliest moment it can vouch for:
the later of its start time and the oldest entry it has forgotten.

When a stream opens, the server:

1. Verifies all tokens and sends `ready`.
2. Registers the stream for live delivery of the tags of every valid token.
3. For each valid `fresh` token, with `since = readAt − clockSkew` (`clockSkew` is 2 seconds by
   default): if `since` is before the horizon, every tag of the token is stale; otherwise each tag
   invalidated after `since` is stale.
4. For the tags of valid `covered` tokens, treats those invalidated within the **handover window** as
   stale (2 seconds plus the coalescing window), or all of them if the window starts before the
   horizon. The client closes the old stream as soon as it sees `ready`, and an invalidation may
   still be waiting there to be coalesced or written.
5. Treats every tag of every invalid token as stale.
6. Sends one `invalidate` event with all stale tags, if there are any.

Because live delivery is registered before catch-up is computed, an invalidation is either in the
catch-up result, delivered live, or both. Duplicates are harmless.

The client does its part: after any unexpected loss of a ready stream, it sends **all** of its tokens
as `fresh` on the next stream. Recent tokens are caught up precisely; tokens older than the horizon
are reported stale and their queries refetch. There is no separate "resync everything" signal.

### Reusing a stream

A client need not open a new stream for every new token. A token is already covered by the ready
stream when both of these hold:

- the stream became ready, with `rejected: 0`, before the client sent the request that returned the
  token, and
- the stream subscribes to every tag of the token.

Every write that commits after that read reaches the stream, because the server registered those
tags before the request arrived. The client still has to apply invalidations of those tags that
arrived while the response was in flight to the query that now holds the token. It keeps the newest
token and presents it, as `covered` or `fresh`, on its next stream. Most refetches return a token
with the same tags, so they need no new stream.

### Limits and refused requests

A client must not send more than the server's limits. When its tokens do not fit, it keeps the most
recently watched ones and reports the rest. A `400` or `413` response is not retried until the set
of tokens changes, because sending the same request again cannot succeed.

A client must also slow down when consecutive streams reject tokens. One rejection is ordinary and
heals when the query refetches. If the new tokens are rejected as well, the server cannot verify the
tokens it signs, and reacting at once every time would refetch in a tight loop.

## Stream events

All event data is compact JSON.

```text
event: ready
data: {"v":2,"rejected":0}

event: invalidate
data: {"tags":["list:42","todo:7"]}

: heartbeat
```

| Event | Contract |
| --- | --- |
| `ready` | Sent exactly once, first. From this point the stream receives live invalidations for every tag of every valid token. `rejected` counts invalid tokens. Clients should report a non-zero value, because a misconfigured secret makes every token invalid. |
| `invalidate` | `tags` is a non-empty array of tags the stream subscribed to. The server coalesces invalidations over a short window (25 ms by default). Events may be lost only together with the stream itself; they may be duplicated. |
| comment | A heartbeat about every 15 seconds. Clients should treat a stream with no bytes for three heartbeat intervals as dead. |

Unknown fields are ignored. Clients ignore unknown event names.

## Delivery between nodes

Nodes share invalidations over a broadcast bus. Every node receives every invalidation and matches it
against its own streams, so the bus has a single channel and no per-tag subscriptions. Publishing
happens after the writing transaction commits, so a refetch never reads the state from before the
write. The bus is best effort, but a bus that knows it may have lost invalidations reports a **gap**.
For example, the Redis bus reports one each time it subscribes again after a reconnect. On a gap, the
node:

1. forgets its catch-up history and moves its horizon to now, so tokens read before the gap are
   stale when they subscribe; and
2. sends every open stream an `invalidate` event with all of its tags.

Losses the bus cannot detect are still lost until the affected queries refetch.

## Non-goals

- Sending query results over the stream
- Replay beyond the catch-up window, persistence, acknowledgements
- Wildcard or pattern tags
- Server-authored frontend query keys
- Cross-origin streams with token transport in the URL
