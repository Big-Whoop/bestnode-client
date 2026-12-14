# 1006: Host names are resolved by the operating system, through `LocalMachine`

- **Status:** accepted
- **Date:** 2026-12-14
- **Decided by:** Claude, fixing a bug Peter reported (client v0.9.2 on Windows)

## Context

Reactor Netty's `HttpClient` resolves host names with Netty's own DNS resolver by default. That resolver finds
the name servers itself and asks them over UDP. On Peter's Windows machine it failed for every host
(`Failed to resolve 'play.bestnode.org' [A(1)] after 2 queries`, the same for `github.com`), while the browser
on the same machine worked. Such failures are known on Windows with VPN adapters, IPv6-only name servers or
DNS that the system handles itself (DNS over HTTPS, NRPT rules). Without names the client can neither connect
nor sign in, update or download engines.

The operating system's resolver (`InetAddress`, `getaddrinfo`) is what the browser and every other program
use, but it blocks the calling thread, and the working rules let nothing wait on an event loop.

## Decision

- Every Reactor Netty client of the client (the WebSocket in `ServerLink`, the device authorization in
  `DeviceAuthorization`, the downloads in `Downloads`) resolves host names with `LocalMachine.hostNames()`.
- `LocalMachine` (ADR 1002) answers each lookup with `InetAddress` on its scheduler of virtual threads and
  completes Netty's promise from there; the event loop never waits.
- Netty's resolver API needs two small classes, a resolver group and a name resolver. They are nested in
  `LocalMachine` and carry `@SchedulerWrapper` too, because they depend on Netty's `EventExecutor`, an
  `Executor`. They do nothing but call back into `LocalMachine`.
- `Downloads` goes through a proxy when the JVM's proxy properties (`http.proxyHost`, `https.proxyHost`,
  `socksProxyHost`) name one. Then the proxy resolves the names, as before, and the client resolves none.

## Consequences

- The client resolves names exactly as the rest of the machine does, including `hosts` entries, VPN rules
  and system DNS settings.
- Netty's DNS cache is gone; the JDK caches successful lookups itself (30 s by default).
- The wrappers are now `ReactiveProcess`, `ReactiveProcessRunner` (ADR 1001) and `LocalMachine` with its two
  nested resolver classes.
