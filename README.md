# BestNode client

BestNode runs tournaments between UCI chess engines. Every engine plays from its owner's machine, so
engine and hardware compete together: the best node wins. This client is the part that runs on that
machine. It starts the user's UCI engines locally, connects out to a BestNode server, and plays the games
the server assigns. It listens on no port.

The server, the web UI and the shared protocol live in
[bestnode-server](https://github.com/Big-Whoop/bestnode-server).

## Status

F02: the client connects to a BestNode server and plays the games it is assigned with one configured
engine. Self-play (F01) still works without a server. Reconnects follow with F06. The feature plan is in the server repository, `docs/features/`.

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

## Playing for a server

```yaml
bestnode:
  engines:
    - name: stockfish
      command: /usr/bin/stockfish
    - name: lc0
      command: /opt/lc0/lc0
  server:
    url: ws://bestnode.example.org/ws/client
    name: box-1               # enough on an open server
    # token: ...              # when the server's configuration has one for this client
  limits:
    announced:                # the first n engines are offered to the server; empty: all
    loaded: 2                 # engine processes running at once
    busy: 1                   # engines searching or pondering at once
```

Run **one client per machine** with all its engines: the limits are what keep the engines of one machine from
sharing its CPU and memory during a game, and the server cannot see that two clients share a machine. With
the defaults the client plays one game at a time; two of its engines may meet, but only without pondering
(with pondering both would search at once). The server schedules within the limits and only enters a second
engine of a client in a tournament when the two can ever meet; the client answers an assignment beyond its
limits with `end`.

The client describes its announced engines one after the other (handshake, options, quit), connects, signs
in and waits for games. For
each seat it starts a new engine process, builds every UCI line from the typed fields of the server's
messages, sends the engine's `info` at most every 100 ms and its `bestmove`, and quits the engine after
the game. A tournament's MultiPV and Ponder setting are set
as the engine's `MultiPV` and `Ponder` options when it has them, and with Ponder on the engine thinks on the
opponent's time (`go ponder`, then `ponderhit` or `stop`). When the connection ends, every engine is ended
and the client exits with 1. Self-play and a server exclude each other.

The protocol module comes from GitHub Packages, so a local build needs a GitHub token with
`read:packages` as `gpr.user`/`gpr.key` in `~/.gradle/gradle.properties` (or `GITHUB_ACTOR`/`GITHUB_TOKEN`),
or `-Pbestnode.local-protocol` after `./gradlew :bestnode-protocol:publishToMavenLocal` in the server
repository.

## License

[Apache License 2.0](LICENSE).
