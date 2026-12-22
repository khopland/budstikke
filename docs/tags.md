# Tag design

A tag names something a query read. A query depends on its tags; a write invalidates the tags it
changed. Tags are not frontend query keys: the server chooses them, and the browser never maps them.

```java
live.reads("list:" + listId);                       // the todos of one list
live.reads("tenant:" + tenant + "/orders");         // a tenant's order collection
live.reads("order:" + orderId, "customer:" + id);   // a detail view that joins two things
```

## Rules

- Match `[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}`. Matching is exact and case-sensitive; there are no
  wildcards.
- Never include PII, secrets, access tokens or user-supplied free text. Tags appear in response
  headers and in the token payload, which the browser can read.
- A query should name everything whose change would change its result. Missing a tag means a stale
  query; an extra tag only costs an extra refetch.
- A write should invalidate every tag whose readers it affects. Adding a todo to list 42 changes
  `list:42`; renaming a customer changes `customer:7` and every list view that shows the name.

## Granularity

Coarse tags (`todos`) are easy to get right and refetch more. Fine tags (`list:42`, `todo:7`) refetch
less but need more care on the write side. Start coarse, and split a tag when a measured refetch
cost says so. A query may name up to 64 tags; a stream up to 1024 distinct tags (both configurable).
`reads` throws when a query names more, so do not name one tag per row of an unbounded list: use the
collection's tag. Many long tags can also exceed the server's response header limit (8 KB in Tomcat by
default), because they appear in both headers.

## Authorization

You do not authorize tags separately. A token is signed for the subject that ran the query, so a
browser can only subscribe to tags that a query it was allowed to run reported. The query endpoint's
own authorization is the only check. See [Tokens](protocol-v2.md#tokens).
