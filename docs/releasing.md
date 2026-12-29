# Releasing the client

A release is made by `.github/workflows/release.yml` (F25, server ADR 0038 and 0041). It builds the installers, the
AppImages, the portable archives and the jar, signs `update.json`, and publishes them as a GitHub release. Installed
clients take the newest release as their update: those with automatic updates on (the default) install it by
themselves within a day, the others show it.

## Before a release

- `main` is green in CI.
- The version is `MAJOR.MINOR.PATCH` and higher than the last release. Nothing else is accepted: no `-rc1`, no
  pre-releases, because installed clients take `releases/latest` as an update and jpackage refuses suffixes on
  Windows.
- The protocol version in `gradle/libs.versions.toml` is the one the servers that should take this client speak
  (it goes into `update.json` as `protocol`).
- The secret `BESTNODE_UPDATE_KEY` is set in the environment `release` (below).

## Starting it

**Every night by itself:** `.github/workflows/nightly.yml` runs at 01:07 UTC (and on *Actions → nightly → Run
workflow*, optionally as a dry run). When `main` changed since the last release in more than documentation and workflows (`docs/`,
top-level Markdown, `.github/`), it dispatches `release.yml` with the next version: the minor goes up when the protocol's
`MAJOR.MINOR` in `gradle/libs.versions.toml` changed since the last release, else the patch. The server's nightly
runs at 03:30 UTC, so that a server release that needs this client finds it.

By hand: *Actions → release → Run workflow* on `main`, with the version (`0.9.1`). The release creates the tag `v0.9.1`
on that commit. It is refused from another branch and when the tag exists already. A pushed tag releases nothing
(server ADR 0069): only `main` reaches the update key.

A tag cannot be released twice. When a run fails, fix the cause on `main` and release the next patch version; delete
a tag only if no release was created for it.

## The Java it uses

Every build and package uses exactly the Temurin JDKs whose SHA-256 is in `.github/actions/pinned-java/temurin.sha256`,
so a break-in at the supplier cannot change a release (server ADR 0069). For a newer Java, replace the five lines, one
per system, in a pull request: the checksums come from Adoptium's release page and are compared with an independent
list (nixpkgs, Homebrew, Scoop) where it has the file. The pull request's `tray` job installs the new files on Windows
and macOS. The image's Java is pinned by the digest in `container/Containerfile`.

## What the run does

1. **`jar`** (on llmb, the only runner that reaches the protocol, server ADR 0020): `./gradlew build catalogueCheck`
   with the version. `catalogueCheck` downloads every Linux build of the catalogue for the runner's architecture,
   checks SHA-256 and size, and asks each build the runner's processor can run for its `id name`; a failure names
   the build and what it wrote, so an upstream change or a wrong pin stops the release.
2. **`package`** (GitHub-hosted: Windows x64, macOS arm64 and x64, Linux x86-64 and aarch64): a `jlink` runtime,
   `jpackage --type app-image` with only the launcher on the class path and the client jar copied into the app folder
   (client ADR 1005), then the image is started headless without any Java on the path and must answer
   `/api/ping`. From that image: the `.msi` (WiX 5, per-user, upgrade code fixed), the `.dmg`, the `.tar.gz` and the
   AppImage (appimagetool 1.9.1 and the static type-2 runtime, pinned by SHA-256); the AppImage is started as well.
   macOS refuses a bundle version starting with 0, so macOS packages count the major version from 1 (release 0.9.0
   is bundle version 1.9.0); file names keep the real version.
3. **`release`**: `update.json` with version, date, runtime (25), the Java its packages and images bring along
   (`runtimeVersion`, the oldest among them, so that an installation with an older one says so), protocol, the jar's
   and the AppImages' URL, SHA-256 and size, signed with Ed25519 over its canonical JSON (`json.dumps(manifest, sort_keys=True, separators=(",", ":"),
   ensure_ascii=False)` without `signature`); `SHA256SUMS`; then the GitHub release with generated notes.

The release's files:

| File | |
|---|---|
| `BestNode-Client-<v>.msi` | Windows x64 |
| `BestNode-Client-<v>-arm64.dmg`, `-x64.dmg` | macOS |
| `BestNode-Client-<v>-x86_64.AppImage`, `-aarch64.AppImage` | Linux |
| `BestNode-Client-<v>-linux-x86_64.tar.gz`, `-linux-aarch64.tar.gz` | Linux, portable |
| `bestnode-client-<v>.jar` | the jar installed clients update to; runs anywhere with Java 25 |
| `update.json` | the signed manifest installed clients read |
| `SHA256SUMS` | checksums of all of the above |

## After a release

- Download one installer and the AppImage and start them once; the run starts the images, not the `.msi` and `.dmg`.
- An installed older client shows the new version under its header (or installs it by itself between games).
- The installers are unsigned: Windows SmartScreen and macOS Gatekeeper warn (see the README) until code signing
  (SignPath Foundation, after the repositories are public).

## The update key

`update.json` is signed with BestNode's Ed25519 update key. The **public** halves of the keys a client trusts are compiled
into it (`UpdateProperties.BESTNODE_KEYS`); `bestnode.update.public-key` overrides them, only for tests. The **private**
half of the one that signs, PEM, is the secret `BESTNODE_UPDATE_KEY` of the environment `release`, which only `main` may
use; it is in neither the repository nor CI logs.

Making a key, putting it in place and changing it: the server's `docs/security-check.md`, "The update key", and its
script `docs/github/update-key.sh`, which only Peter runs. With a leaked key, whoever can also change the release files
can sign an update that every client installs: replace it at once and say so in the release notes.
