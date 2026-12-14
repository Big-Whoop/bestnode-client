# 1009: In a container the client knows it, and the container is the machine

- **Status:** accepted
- **Date:** 2026-12-14
- **Decided by:** Peter, merging the F31 spec ([bestnode-server PR 117](https://github.com/Big-Whoop/bestnode-server/pull/117)) with its recommendations
- **Builds on:** server [0049](https://github.com/Big-Whoop/bestnode-server/blob/main/docs/decisions/0049-container-images.md)
  (the images), [1003](1003-web-ui-on-the-client.md) (the UI's start key), [1005](1005-launcher-is-its-own-program.md) (the launcher)
- **Amends:** [1002](1002-local-machine-wrapper.md) (one file write outside `LocalMachine`, below)

## Context

F31 ships the client as an image for Docker and rootless Podman. Inside a container several things the installed
client does make no sense or go wrong: there is no desktop for a browser, a tray icon or a login item; the UI must
listen on the container's network to be reached through a published port; the machine the engines may use is what
the container allows (`cpus`, `mem_limit`), not the host; and when an engine takes more memory than the container
has, the kernel's OOM killer may pick the client's JVM instead of the engine, which ends every game of the client.

## Decision

- The image sets `BESTNODE_CONTAINER=true` (`bestnode.container`). In this mode the client opens no browser, shows no
  tray icon and offers no login item (the container's restart policy starts it); the UI says so instead of offering
  switches that cannot work, and an update that needs a new Java runtime asks for a new image instead of an installer.
- The UI binds `0.0.0.0` inside the container, protected by the start key of 1003. The Compose file and the Quadlet
  unit publish the port on `127.0.0.1` only. The UI answers only to the host and port the browser uses, so the port
  inside and outside is the same (`BESTNODE_UI_PORT` in both). The start key is logged as a `localhost` link.
- The machine is the container: `Hardware.cores()` is the smaller of the physical cores and the CPUs the JVM sees
  (the JVM reads the cgroup's CPU quota and memory limit), so the Play tab's automatic and hard limits (F22) stay
  inside what the container allows. A hard limit above it is refused at start with both numbers.
- Every engine process the process executor starts gets `oom_score_adj` 1000: when memory runs out the kernel kills
  an engine first, never the client. An engine killed with SIGKILL is logged with that likely cause.
- That write is done by `ReactiveProcess` itself, right after `ProcessBuilder.start()` and before the pid is handed
  on, on its own virtual-thread scheduler, not through `LocalMachine` as the spec first said (an exception to 1002).
  The score belongs to starting the process, and it must be set before anyone can send the engine a `setoption name
  Hash`: through `LocalMachine` it would be a second, unordered step that an engine allocating at once could beat.
- Self-update stays on in the container, as on a desktop: the launcher installs into the volume, and a newer image's
  bundled jar always wins over the volume's. `BESTNODE_UPDATE_CHECK=false` makes the image exactly what runs.

## Consequences

- Nothing in the client starts a container, and the container mode changes no rule: the only new behaviour that
  touches the system is the write to `/proc/<pid>/oom_score_adj`, by the process executor for its own children
  (Linux only; elsewhere, or when refused, it is skipped).
- The JVM's own memory is capped (`-Xmx512m` in the image) so that the container's memory goes to the engines.
- A user who wants another port changes `BESTNODE_UI_PORT`, not only the published port.
