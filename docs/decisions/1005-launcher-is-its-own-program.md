# 1005: The update launcher is a small program of its own

- **Status:** accepted
- **Date:** 2026-12-14
- **Decided by:** Peter (decision card in the F25 thread, "Own small program", 2026-12-14)
- **Follows:** bestnode-server [0041](https://github.com/Big-Whoop/bestnode-server/blob/main/docs/decisions/0041-client-updates-itself.md) (the client updates itself in its own JVM)

## Context

Server ADR 0041 has the installation start a small launcher that loads the newest verified client jar from
`~/.bestnode/app/` in a class loader of the same JVM, and switches to a new version between games. The switch has
to start the new version after the old one closed its application context and freed Reactor's and Reactor Netty's
shared threads. Some thread must outlive the old version and start the new one. The client's rules (nothing waits,
no threads of our own, Reactor only) cannot hold for that thread. If the old version started the new one on one of
its own threads instead, its schedulers and classes would stay in memory after every update.

## Decision

- The launcher, `ch.fahsel.bestnode.launcher.Launcher`, is a program of its own:
  - It lives in its own Gradle source set `launcher` and is packed as `bestnode-launcher.jar`, the installers' main jar.
  - It is plain Java: no Spring, no Reactor, no dependency. It is not part of the client application and not under the client's ArchUnit rules.
  - Its main thread may wait, on a queue, for the running client to ask for a switch.
- The launcher's process:
  1. It picks the newest version folder that has a jar whose SHA-256 matches `verified`, a `runtime` this JVM has, and no `broken`.
  2. It starts that version's `Main-Class` in a `URLClassLoader` whose parent is the platform class loader.
  3. If no version folder fits, it starts the installation's own jar.
  4. A version that throws while starting is marked `broken`, and so is one that was `tried` before but never wrote `started`.
- The client calls `Launcher.switchVersion(Runnable)` through reflection from the system class loader (`update.LauncherBridge`). The `Runnable` closes the client's context and frees the shared threads (`LocalMachine.releaseSharedThreads`). The launcher runs it on its main thread, closes the old class loader and starts the version it picks then.
- The client application keeps all its rules. Its side of the update (`update` package) is Reactor like the rest. It downloads through `catalogue.Downloads`, the same checked downloader the engines use, so no further package uses an HTTP client.

## Consequences

- The launcher holds the one waiting thread of the installed client, and it holds nothing else. Its own tests (`LauncherTests`) start fake client jars in class loaders, mark broken versions and switch.
- A change to the launcher reaches users only with a new installation, since it is the installation's main jar.
  It is kept small and stable.
