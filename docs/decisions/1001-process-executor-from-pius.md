# 1001: The process executor comes from PIUS

- **Status:** accepted
- **Date:** 2026-12-11
- **Decided by:** Peter

## Context

The client runs UCI engines as local processes for hours. It needs their output as a stream of lines,
stdin as a conversation, and a cancel that ends the engine and every child it started. The original
enginetournament project had a first reactive process runner; Peter developed the idea further in PIUS,
where it is proven on production servers.

## Decision

The PIUS process executor (`ReactiveProcess`, `ReactiveProcessRunner`, `WithheldEnvironment` and the request
and result types) is copied into `ch.fahsel.bestnode.client.process` and adapted. Its tests come along.
`BESTNODE_*` variables are withheld from engine processes, so the client's token never reaches an engine.

## Consequences

- F01 adapts it to engines that run a whole game: a timeout per answer (`readyok`, `bestmove`) instead of
  one for the whole process, and engine output logged at DEBUG, since `info` lines would flood the log.
- `ReactiveProcess` and `ReactiveProcessRunner` are `@SchedulerWrapper` classes: they read and write pipes
  on virtual threads and use `Process.onExit()`.
