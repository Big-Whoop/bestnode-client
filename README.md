# BestNode client

BestNode runs tournaments between UCI chess engines. Every engine plays from its owner's machine, so
engine and hardware compete together: the best node wins. This client is the part that runs on that
machine. It starts the user's UCI engines locally, connects out to a BestNode server, and plays the games
the server assigns. It listens on no port.

The server, the web UI and the shared protocol live in
[bestnode-server](https://github.com/Big-Whoop/bestnode-server).

## Status

F01: the client runs configured UCI engines and plays a self-play game between them. The connection to
the server follows with F02. The feature plan is in the server repository, `docs/features/`.

## Build

Java 25 and the Gradle wrapper (Kotlin DSL):

```sh
./gradlew build
```

## Configuration

`src/main/resources/application.yml`, overridden by environment variables or an `application-local.yml`
next to the jar (ignored by git). Never commit a token.

## Self-play

Configure one or two engines and switch self-play on, for example in `application-local.yml`:

```yaml
bestnode:
  engines:
    - name: stockfish
      command: /usr/bin/stockfish
      options:
        Hash: 64
        Threads: 1
        "[Skill Level]": 20   # names with spaces or underscores go in brackets
  selfplay:
    enabled: true
    white: stockfish
    black: stockfish          # the same engine twice runs as two processes
    time: 60s
    increment: 1s
    pgn-directory: games
```

```sh
./gradlew bootRun --args='--spring.config.additional-location=file:application-local.yml'
```

The client checks the options against what the engine reports, plays one game with a clock, writes it as
PGN into `games/` and exits with 0, or with 1 when the game could not be played. Engine output is logged at
DEBUG under `ch.fahsel.bestnode.client.process.output.<executable>`.

## License

[Apache License 2.0](LICENSE).
