# Contributing

SSE Query Bridge is experimental. Discuss large API or protocol changes in an issue before coding.

## Local checks

```bash
cd java && mvn test
```

```bash
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm build
corepack pnpm typecheck
corepack pnpm test
```

Keep changes small and add the narrowest test that proves behavior. Java and TypeScript protocol
tests must share `protocol/fixtures/v1.json`; do not create language-specific fixture copies.

Protocol changes must preserve the published contract or introduce a new protocol version. Never
promise replay, persistence, ordering across connections, or exactly-once delivery. Security
controls at trust boundaries are not optional.

By contributing, you agree that your contribution is licensed under Apache-2.0.
