# Security

## Supported versions

The latest 0.x release receives security fixes while the project works toward v1. The 0.x API is
still experimental and does not yet carry a long-term compatibility promise.

## Report a vulnerability

Use GitHub's private **Security → Report a vulnerability** flow for this repository. Do not open a
public issue containing exploit details, credentials, personal data, or secrets. Include affected
versions or commits, impact, reproduction steps, and any suggested mitigation.

## Deployment contract

The host application owns authentication and authorization:

- Prefer same-origin HTTPS and secure, HttpOnly cookies. Native `EventSource` cannot attach an
  arbitrary authorization header.
- Authorize every normalized topic for the current principal before accepting the stream. Never
  permit an empty, wildcard, or unfiltered browser subscription.
- Never place PII, secrets, access tokens, or user-supplied free text in a topic. Subscription URLs
  may be captured by browsers, proxies, observability systems, and access logs.
- Apply connection, topic-count, URL-length, event-size, rate, and per-client queue limits. Close
  slow clients rather than buffering without a bound.
- Use normal web controls for the endpoint: TLS, secure cookies, origin policy, CSRF analysis, log
  redaction, and least-privilege Redis credentials/network access.

Cross-origin bearer-token transport and a bespoke authorization framework are outside protocol v1.
See [topic design](docs/topics.md) and the [protocol](docs/protocol-v1.md).
