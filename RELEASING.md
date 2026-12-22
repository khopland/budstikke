# Releasing

Publishing a GitHub release tagged `v<version>` starts
[`.github/workflows/release.yml`](.github/workflows/release.yml). It takes the version from the tag,
runs every test, publishes both npm packages, and then signs the Java modules and publishes them to
Maven Central. Publishing the GitHub release is the only approval.

## A release

1. **Update the changelog** in a pull request: move what is under `## Unreleased` in
   [`CHANGELOG.md`](CHANGELOG.md) to a section such as `## 0.4.0 - 2027-01-15`, and update the links
   at the bottom and the version in [`docs/quickstart.md`](docs/quickstart.md).
2. **Publish a GitHub release** on `main` with the tag `v<version>` and the changelog section as its
   notes. Use the *Releases* page, or:

   ```bash
   VERSION=0.4.0
   git fetch origin main
   git show origin/main:CHANGELOG.md | awk -v v="$VERSION" '/^## /{p=($2==v);next} p' |
     sed "s#](docs/#](https://github.com/khopland/budstikke/blob/v$VERSION/docs/#g" |
     gh release create "v$VERSION" --target main --title "Budstikke $VERSION" --notes-file -
   ```

3. **Wait for the workflow.** Maven Central usually serves the release within half an hour.
4. **Move `main` to the next snapshot** in a pull request, so snapshot builds sort after the release:

   ```bash
   ./mvnw -f java/pom.xml -Pwith-examples org.codehaus.mojo:versions-maven-plugin:2.19.1:set \
     -DnewVersion=0.5.0-SNAPSHOT -DprocessAllModules -DgenerateBackupPoms=false
   ```

   Set the version in both `js/packages/*/package.json` files to match, for example `0.5.0-dev.0`.
   In `java/pom.xml`, point `api.baseline.version` at the release so API changes are checked against it.
   After 0.4.0, also add `postgres` to `includeModule` there: it has no earlier release to compare with.

## Trying a release first

A tag with a suffix, such as `v0.4.0-rc.1`, needs no changelog section. It publishes to npm under the
`next` tag, which tests trusted publishing, and signs the Java modules without uploading them. Add
`--prerelease` to the command above and write the notes by hand.

## If the workflow fails

Nothing reaches Maven Central unless npm succeeded. Fix the cause, then use *Re-run failed jobs*, or
*Actions → Release → Run workflow* with the tag. Packages already on npm are skipped. The build
always uses the tagged commit, so if the fix is in the code, release a new version instead. Neither
registry accepts the same version twice.

## One-time setup

- **npm:** each package needs a trusted publisher, set on its settings page on npmjs.com: GitHub
  Actions, user `khopland`, repository `budstikke`, workflow `release.yml`, environment `release`,
  allowed to publish directly. A new package has to exist first, so publish a pre-release of it by
  hand and approve it under *Staged Packages*.
- **Maven Central:** the `io.github.khopland` namespace is verified on the
  [Central Portal](https://central.sonatype.com).
- **Secrets:** `GPG_PRIVATE_KEY` and `GPG_PASSPHRASE` are repository secrets. `CENTRAL_USERNAME` and
  `CENTRAL_PASSWORD`, the Central Portal user token, are secrets of the `release` environment, which
  override repository secrets with the same name. If the upload fails with a 401, replace them there:
  `gh secret set CENTRAL_USERNAME --env release`, then the same for `CENTRAL_PASSWORD`.
- **Environment:** `release` accepts `main` and `v*` tags.
