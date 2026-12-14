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
  1. The client chooses which version runs, never the launcher. `~/.bestnode/app/current` names that version, or
     `bundled` for the installation's own jar. The client writes it when it installs a version, goes back, or
     undoes one. A downloaded version that was not chosen is never started.
  2. The launcher starts the chosen version if its jar matches `verified`, its `runtime` fits this JVM and it is
     not `broken`. Otherwise it starts the newest version that started before, and the installation's jar last.
  3. Each version runs in a `URLClassLoader` whose parent is the platform class loader. A Spring Boot jar is
     unpacked once next to it, because Boot's `nested:` URLs need handlers on the system class loader.
  4. A version that throws while starting is marked `broken`. So is one that was `tried` before but never wrote
     `started`: it hung, the JVM died, or it was quit in its first minutes. A new version that fails this way is
     not tried again, and the next release replaces it.
- The clients register no shutdown hook of their own under the launcher. The launcher has one, which closes the running client (`Launcher.closeOnExit`), so that no hook keeps a closed version's class loader.
- The client calls `Launcher.switchVersion(Runnable)` through reflection from the system class loader (`update.LauncherBridge`). The `Runnable` closes the client's context and frees the shared threads (`LocalMachine.releaseSharedThreads`). The launcher runs it on its main thread, starts the chosen version, and closes the previous version's class loader at the next switch, once its last threads have ended. A second request from a version that has already been switched away from is dropped.
- The client application keeps all its rules. Its side of the update (`update` package) is Reactor like the rest. It downloads through `catalogue.Downloads`, the same checked downloader the engines use, so no further package uses an HTTP client.

## Consequences

- The launcher holds the one waiting thread of the installed client, and it holds nothing else. Its own tests (`LauncherTests`) start fake client jars in class loaders, mark broken versions and switch.
- A change to the launcher reaches users only with a new installation, since it is the installation's main jar.
  It is kept small and stable.
