# 1002: Files and the host name go through `LocalMachine`

- **Status:** accepted
- **Date:** 2026-12-12
- **Decided by:** Peter, by approving the F01 spec

## Context

F01 writes each self-play game as a PGN file and puts the machine's name into it. Writing a file and
looking up the host name are blocking calls in Java. The working rules allow blocking I/O only at the edge,
on virtual threads, and hand-offs only in classes annotated `@SchedulerWrapper`; annotating another class is
a decision.

## Decision

- `ch.fahsel.bestnode.client.reactive.LocalMachine` is a `@SchedulerWrapper`. It writes files and looks up
  the host name, each call on a scheduler of virtual threads that it owns, and returns a `Mono`.
- Spring closes it with the context, which disposes the scheduler.
- Further blocking calls on the local machine (reading files, for example) belong in this class and need
  no further ADR. Anything else that needs a hand-off does.

## Consequences

- The wrappers are now `ReactiveProcess`, `ReactiveProcessRunner` (ADR 1001) and `LocalMachine`.
