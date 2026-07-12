# Topic design

Topics are backend/frontend routing names, not frontend query keys. Version 1 matches them exactly
and case-sensitively.

Use stable, low-cardinality names that describe a resource collection or view:

```text
tenant:acme/orders
tenant:acme/order-summary
```

Follow these rules:

- Match `[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}`.
- Never include PII, secrets, access tokens, or user-supplied free text. Topics appear in request
  URLs and may be retained in browser history, proxy logs, and access logs.
- Keep authorization obvious. A principal allowed to request one tenant's topic must not thereby
  gain another tenant's topic.
- Prefer one topic shared by related query keys over encoding frontend cache structure in the
  backend.
- Treat renaming as a coordinated backend/frontend change. v1 has no wildcard matching or topic
  aliases.

A request has at most 64 distinct topics and a 4096-byte request target by default. Deployments may
lower these limits. See the [protocol contract](protocol-v1.md) for normative behavior.
