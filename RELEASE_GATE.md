# v1 release gate

This is the living go/no-go checklist for the first stable release. A checked item must point to
durable evidence: a CI run, registry page, issue, report, or consumer commit. The old v0.2 release
record remains available in Git history; its results do not approve a v1 candidate.

## Hard blockers

- [x] The source repository and issue tracker are public, and public consumers can privately report
  vulnerabilities through the [security advisory form](https://github.com/khopland/budstikke/security/advisories/new).
- [ ] Every promised Java, Spring Boot, Node, TanStack Query, Redis, and browser row passes on the
  exact release commit. Untested rows are removed from `docs/compatibility.md`.
- [ ] A real-ingress test records immediate `ready` delivery, heartbeat behavior, stream-swap churn, p50/p95/p99
  invalidation latency, heap/RSS, CPU, file descriptors, queue drops, reconnect churn, and cleanup
  at the advertised connection cap.
- [ ] One application outside this repository installs both ecosystems' candidate artifacts and
  records its build and runtime result.
- [ ] No known high or critical production vulnerability remains; dependency, code, secret, and
  license checks are enabled or a visible release decision accepts the gap.
- [ ] Main and release tags are protected by reviewed PRs and required CI/API/security checks.
- [ ] The changelog, migration guide, support policy, security route, registry metadata, and GitHub
  Release are ready for the same commit.
- [ ] Signing, checksums, SBOM, provenance, partial-publish recovery, and post-publish verification
  have each been exercised in a dry run.

Subscriptions are authorized by signed tokens, and the host application's Spring Security
configuration owns endpoint access. The release gate requires the shared-secret requirement for
multiple nodes and the subject binding (`LiveSubjectResolver`) to remain explicit in security and
quickstart documentation.

## Automated gates

| Gate | Command or workflow | Required result |
| --- | --- | --- |
| Java, examples, Redis, and API compatibility | `./mvnw --batch-mode --no-transfer-progress -f java/pom.xml verify -Pwith-examples` | Pass on JDK 21 and 25, including Testcontainers, and japicmp once it is re-enabled against a v2 baseline. |
| JavaScript API and packages | From `js`: `corepack pnpm build && corepack pnpm check:api && corepack pnpm typecheck && corepack pnpm test && corepack pnpm check:packages` | Pass, including publint, ATTW, clean Node import, and Vite bundling from tarballs. |
| Documentation | From `js`: `corepack pnpm check:docs` | Every repository-local Markdown path resolves. |
| Browser integration | `Browser integration (Chromium, Firefox and WebKit)` CI job | All three browsers connect to the real MVC endpoint and observe invalidation-driven refetch. |
| Dependency and code scanning | `Security` workflow | No known vulnerability in the published modules or the pnpm lockfile. CodeQL reports no open high or critical alert. |
| Candidate artifacts | `Release candidate dry run` workflow | Upload one commit-addressed file-based Maven repository, the npm tarballs verified by the package checks, their SBOMs and `SHA256SUMS`. |
| Clean consumer | Build a standalone application with a fresh Maven cache and npm install state | Resolve only the staged repository/tarballs; never workspace modules or a developer cache. |
| Version match | Tagged `Release` workflow | Tag, Maven modules, and both npm packages use the same non-development version. |

## Candidate procedure

1. Freeze features and create the intended release commit with one version across Maven and npm.
2. Run **Release candidate dry run** for that commit and download
   `release-candidate-<commit-sha>`.
3. In a clean consumer, point Maven at the extracted `maven/` directory and install the two npm
   packages from `npm/*.tgz`. Record the candidate workflow, SHA, artifact checksums, consumer
   commit, runtime matrix, and results below.
4. Run the real browser and ingress scenarios, including reconnect and catch-up, query churn, Redis
   outage/recovery, slow clients, and complete disposal.
5. Resolve every blocker above without changing the candidate commit. A public-contract or runtime
   change creates a new candidate and restarts the evidence window.
6. Before the first release under the Budstikke name, publish both npm packages once by hand and
   configure trusted publishing for them. npm accepts trusted publishing only for packages that
   already exist, so without this the tag would reach Maven Central and then fail on npm.
7. Tag the approved unchanged commit, publish both registries, verify their contents from fresh
   consumers, and create the GitHub Release. Do not call the release complete after only one
   registry succeeds.

## Candidate evidence

| Evidence | Link or result |
| --- | --- |
| Candidate version and commit | Pending |
| Release-candidate workflow | Pending |
| Maven repository checksum and clean consumer | Pending |
| npm tarball checksums and clean consumer | Pending |
| Chromium, Firefox and WebKit run | Pending |
| Supported runtime matrix | Pending |
| External adopter commit and runtime result | Pending |
| Ingress capacity/latency/resource report | Pending |
| Vulnerability, code, secret, and license checks | Pending |
| Maven Central publication and fresh resolution | Pending |
| npm publication and fresh install | Pending |
| SBOM, signatures, and provenance | Pending |
| GitHub Release and migration notes | Pending |

Release only when every hard blocker is checked, every automated gate is green on the release
commit, and every evidence row points to a durable result.
