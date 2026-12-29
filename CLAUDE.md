# BestNode client

Shared context for everyone working in this repository, humans and AI agents alike. The decisions that
span both repositories, the feature process and the protocol live in
[bestnode-server](https://github.com/Big-Whoop/bestnode-server): its `CLAUDE.md`, `docs/decisions/` and
`docs/features/`. This file holds what is specific to the client.

## What the client is

A Spring Boot application without a web server. It runs the user's UCI engines as local processes,
connects out to a BestNode server over one WebSocket and plays the games it is assigned. It accepts
connections only for its web UI (ADR 1003): on the loopback interface, or from a browser holding the start key
(or remembered since it held one) when started with `bestnode.ui.address`; and it never runs anything the server sends as text: every UCI line is built by the client from
typed protocol fields and checked (FEN syntax, moves in UCI notation, only options the engine reported).
It starts only programs from its own configuration.

## Working rules

**Nothing waits.** Main code never blocks a thread: no `block`, `join`, `get`, `waitFor`, `sleep`. What
follows from something is composed with Reactor operators. Blocking I/O, writing to an engine and files,
runs on a virtual-thread scheduler at the edge; only an engine's output is read on platform threads (ADR 1011).

**Reactor is the only asynchronous model.** No threads of our own, executors, futures, `@Async`,
`@Scheduled` or parallel streams, because a cancel does not travel through them and would leave an engine
running. Timers are `Mono.delay` and `Flux.interval`.

**Hand-offs only in wrappers.** `subscribeOn`, `publishOn`, `Schedulers`, executors and futures appear only
in classes annotated `@SchedulerWrapper`. Annotating another class is a decision with an ADR.

**Subscribe only in a Lifecycle.** `subscribe` is called only in the `start` of a Spring `Lifecycle`;
everything else is a branch of the stream it belongs to, or is returned to the web UI's server, so that a
cancel reaches every engine process.

**State lives in the subscription.** What a pipeline accumulates lives in its operators or inside
`Flux.defer`, never in a field captured when the pipeline is built.

**Only the process executor starts processes** (`process.reactive`), **only `link` talks to the
server**, and **only `ui` serves HTTP** (ADR 1003).

**Conventions.** Constructor injection only; configuration through `@ConfigurationProperties` records named
`*Properties`, never `@Value`; host names and URLs only in configuration; no deprecated API; no generic
exceptions; no `System.out`; loggers are `private static final Logger LOG`; test classes end in `Tests`;
no `@Disabled`; in the web UI only the named colours of the palette in `index.css`, the server's (ADR 1004). The
palette is Peter's (server ADR 0036): a colour is changed, added or removed only with his consent, asked as a
single explicit question about that one change, never inferred from a mockup, a list of questions or a spec;
without it, pick an existing name (checked by `palette.test.ts`, which holds the approved palette).

All of the above are ArchUnit rules except "state lives in the subscription", "host names and URLs only in
configuration" and, in the client, "starts only programs from its own configuration", which reviews check, and
the palette, which `palette.test.ts` checks. The rules are in `src/test/java/.../architecture/`, and every test fails when Reactor dropped a signal during it
(`DroppedSignalsExtension`).

**Every text in every language** (server ADR 0064, F48). No text a user sees is written in the code: the web UI takes
it with `t()` and the Java side with `Text.of(key, ...)`, from the language files in `src/main/resources/i18n/`, one per
language. A new or changed text goes into `en.json` and every other language file in the same pull request;
German there uses Swiss "ss" (never "ß") and "du" (glossary in the server's `docs/i18n.md`). Log lines stay
English. `i18n.test.ts` checks that the files have the same keys and placeholders.

**Architecture rules are decisions.** A rule, or an exception in it, is never changed or skipped to make a
build green, and no test is disabled for it. Change the code. If a rule itself is wrong, stop and ask
Peter; the change gets an ADR.

## Build

```sh
./gradlew build
```

Java 25. CI runs the same command on the self-hosted runners on llmb (`.github/workflows/ci.yml`).

## Language

English in code, comments, docs and commits.
