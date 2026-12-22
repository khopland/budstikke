# Contributing

Budstikke is experimental. Discuss large API or protocol changes in an issue before coding.
Use JDK 21 and Node.js 22.18 or newer; the Maven wrapper and `packageManager` field pin Maven and
pnpm.

## Local checks

```bash
./mvnw --batch-mode --no-transfer-progress -f java/pom.xml verify
```

```bash
cd js
corepack pnpm install --frozen-lockfile
corepack pnpm build
corepack pnpm check:api
corepack pnpm typecheck
corepack pnpm test
corepack pnpm check:packages
corepack pnpm check:docs
```

The real-browser integration test needs the local Java artifacts and Playwright browsers:

```bash
./mvnw --batch-mode --no-transfer-progress -f java/pom.xml install -DskipTests
cd js
corepack pnpm exec playwright install chromium firefox webkit
corepack pnpm test:browser
```

The adapter's tests run on both the newest TanStack Query in the lockfile and the oldest supported
one. To raise the oldest version, change the range in `js/pnpm-workspace.yaml` and the
`query-core-oldest` alias in `js/packages/tanstack-query/package.json` together.

Keep changes small and add the narrowest test that proves behavior. Java and TypeScript protocol
tests must share `protocol/fixtures/v2.json`; do not create language-specific fixture copies.

Protocol changes must preserve the published contract or introduce a new protocol version. Never
promise replay, persistence, ordering across connections, or exactly-once delivery. Security
controls at trust boundaries are not optional.

Maven verification can reject binary- or source-incompatible Java changes relative to
`api.baseline.version` in `java/pom.xml`. The check is switched off (`japicmp.skip`) while protocol
v2 deliberately breaks the 0.2.0 API; turn it back on once a v2 release is the baseline. TypeScript API reports are checked into each package's
`etc` directory. When a TypeScript API change is intentional, run `corepack pnpm update:api` after
the build and include the report diff in the review. Update the Java baseline only after the new
stable version has been published.

Maintainers release by publishing a GitHub release; see [`RELEASING.md`](RELEASING.md).

By contributing, you agree that your contribution is licensed under Apache-2.0.
