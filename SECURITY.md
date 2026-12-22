# Security

## Supported versions

Only the latest 0.x release receives security fixes while the project works toward v1. The 0.x API
is experimental and does not carry a long-term compatibility promise.

## Report a vulnerability

Use GitHub's private **Security → Report a vulnerability** flow. Do not open a public issue
containing exploit details, credentials, personal data, or secrets. Include affected versions or
commits, impact, reproduction steps, and any suggested mitigation.

The source repository is currently private, so this reporting route is available only to existing
collaborators. Public repository access and a public-consumer reporting route are release blockers
for v1; do not describe v1 as supported until both are available.

## Deployment contract

The host application owns authentication. Subscriptions need no separate authorization: a stream
accepts a tag only with a token the server signed for the current subject, and a token is only
issued in the response of a query that subject was allowed to run.

- Protect `POST /budstikke/live` with the same authentication as the rest of the API. Prefer
  same-origin HTTPS and secure, HttpOnly cookies.
- Keep `budstikke.secret` secret, at least 32 random bytes, and the same on every node. Anyone
  holding it can mint tokens for any subject. Rotating it invalidates every token; clients recover by
  refetching.
- Tokens are bound to the subject from `LiveSubjectResolver` (by default the principal name, or the
  empty string when anonymous). If anonymous users can read different data, bind tokens to something
  that tells them apart, such as a session id.
- Tags are readable by the browser. Never put PII, secrets or user-supplied free text in a tag.
- The stream endpoint takes a JSON body, so cross-site pages cannot call it without a CORS preflight.
  If your CSRF protection applies to every `POST`, exempt the endpoint or pass the token through
  `createLive({ headers })`.
- Keep the connection and request limits. Use normal controls for the rest: TLS, log redaction, and
  least-privilege Redis credentials and network access.

A stream checks its subject only when it opens. After a logout or a revoked permission it can keep
reporting tag names until it closes, at the latest after `budstikke.connection-timeout` (30 minutes by
default); call `live.close()` in the browser on logout. Data is never at risk, because every refetch
goes through the query endpoint's own authorization.

An invalidation reveals only that a tag the subscriber already knew about may have changed. See
[tag design](docs/tags.md) and the [protocol](docs/protocol-v2.md).
