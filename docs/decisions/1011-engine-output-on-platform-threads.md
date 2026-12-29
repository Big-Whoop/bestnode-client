# 1011: An engine's output is read on a platform thread

- **Status:** accepted
- **Date:** 2026-12-26
- **Decided by:** Peter, 2026-12-26, on the question whether the client may read the engines' output on platform threads
- **Amends:** server [0003](https://github.com/Big-Whoop/bestnode-server/blob/main/docs/decisions/0003-reactive-working-rules.md)
  (rule 2, "blocking I/O only at the edge, on virtual threads"), [1001](1001-process-executor-from-pius.md)

## Context

Java reads a process's output with a call that keeps the carrier thread of a virtual thread while it waits. The JDK
makes up for it with spare carriers, but only at the moment a read begins to wait, and a spare one that had nothing to
do for 30 seconds ends. On Java 25, once at least as many processes are silent as the machine has logical CPUs and
nothing else ran for 30 seconds, no carrier is left and nothing brings one back: no virtual thread of the JVM runs
again.

Held games (F24, F53) make this happen: all engines stay loaded and are silent for as long as the pause lasts. The client
then does not connect again after a server update, and cannot send its engines a `go`, because both need a virtual
thread. The hand test of F53 (26 games, two clients) found it; both clients stopped until they were restarted.

## Decision

- `ReactiveProcess` reads the output on a scheduler with platform threads (`Schedulers.newBoundedElastic`, daemon
  threads), one per running process, made and closed by `ReactiveProcessRunner`.
- Everything else stays on virtual threads: starting, writing to the engine, files, host names. Those calls end soon.
- The exception is for this read only. Another blocking call that may wait without an end needs its own ADR.

## Alternatives

- The JVM option `jdk.virtualThreadScheduler.parallelism`: counts only from the start of the JVM, and the client
  updates itself within the running one (ADR 1005).
- A timer that uses a virtual thread every few seconds, so that a spare carrier stays: fails when the computer sleeps
  for longer than 30 seconds.

## Consequences

- One platform thread per loaded engine, each about as large as its stack; the engine process itself is far larger.
