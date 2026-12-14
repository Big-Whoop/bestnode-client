# BestNode client

BestNode runs tournaments between UCI chess engines. Every engine plays from its owner's machine, so
engine and hardware compete together: the best node wins. This client is the part that runs on that
machine. It starts the user's UCI engines locally, connects out to a BestNode server, and plays the games
the server assigns. It is set up and run from its own web UI in the browser.

The server, the web UI and the shared protocol live in
[bestnode-server](https://github.com/Big-Whoop/bestnode-server).

## Status

F10: the client has a web UI for its engines, servers and limits, starts offline and connects to one server
when the user says so; it plays with several engines within its limits (F09). Self-play (F01) still works
without the UI. F06: a lost connection is reconnected by itself; F12: the engines play on across it. The feature plan is in the server repository, `docs/features/`.

## Build

Java 25 and the Gradle wrapper (Kotlin DSL):

```sh
./gradlew build
```

## Start and the web UI

```sh
java -jar bestnode-client.jar
```

The client starts **offline** and opens the default browser on its web UI, `http://localhost:8357`. There you

- add, edit, enable, disable and remove engines: pick the UCI executable with the file selector, then let the
  client read the engine's options and change them in a form built from what the engine reports (only values
  that differ from the engine's defaults are saved; `MultiPV`, `Ponder` and `UCI_ShowWDL` are set by the
  tournament);
- let an engine join matching tournaments by itself (auto-join, F21): in the engine's dialog, switch it on and
  set what it plays (variants, time per side as base + 40 × increment, MultiPV, pondering, formats, games,
  tournaments at once, whose tournaments). When a tournament with auto-join starts on a connected server and has
  a free slot, the server may enter the engine; changes reach connected servers at once;
- add the servers you play for and connect to one of them. The client never connects by itself at start; once
  a connection made by hand is signed in, the client reconnects by itself when it is lost (at once, then from
  1 s doubling to 30 s), but not after a refusal or an incompatible protocol, and Disconnect stops it. Engines
  are kept across a lost connection (F12): a searching engine searches on, its `bestmove` is sent as soon as
  the server assigns the seat again, and a seat not assigned again within 30 s (`bestnode.reassign-timeout`)
  is ended with its engine. Disconnecting while games run asks whether to wait for them (new games are refused) or to
  leave now (the games are lost);
- set how many engines may be loaded and busy at once (General);
- follow the connection, the running games, the engines in use and the log (Status).

Everything is saved in one YAML file, `~/.bestnode/client.yaml` (`--bestnode.settings-file=...` to put it
elsewhere). It uses the client's property names, so it can also be edited by hand while the client is not
running; the UI rewrites it on every save and does not keep comments. It may hold tokens and is readable only
by you. Settings for engines, servers or limits in a profile file (`application-<profile>.yml`) win over it, so
keep them there or in the file.

**Protection.** The UI can make the client start programs. By default it listens on `127.0.0.1` only and needs no
key: anything running on this machine can use it, but web pages in the browser cannot (requests with a foreign
`Host` or `Origin`, or changes that are not JSON, are refused). Starting the client a second time with the same
settings file opens the browser on the running one and exits.

**Another machine's browser.** By default the UI listens on `127.0.0.1` only. On a machine without a desktop,
either tunnel (`ssh -L 8357:localhost:8357 host`, then open `http://localhost:8357`) or start the client with
`--bestnode.ui.address=0.0.0.0`: the UI then answers to the machine's host name and addresses (and the names in
`bestnode.ui.allowed-hosts`), and it needs a key: each start creates one, logs one address with it per interface
and writes it to `ui-key` next to the settings file; the browser that opens such an address gets a cookie for this
start, and 10 wrong keys within a minute lock an address out for a minute. It is plain HTTP: whoever can read the
traffic can take the key, so use this only in a trusted network (home LAN, VPN).

| Property | Default | |
|---|---|---|
| `bestnode.settings-file` | `~/.bestnode/client.yaml` | the file the UI writes |
| `bestnode.ui.port` | `8357` | |
| `bestnode.ui.address` | `127.0.0.1` | `0.0.0.0` for a browser on another machine |
| `bestnode.ui.open-browser` | `true` | without a desktop the client only logs the address |
| `bestnode.ui.allowed-hosts` | none | further host names beyond loopback |

## Setup and the engine catalogue

With an empty settings file the browser opens on the setup wizard (`#/setup`; General → *Run setup again* later):
the server and the sign-in, how much of this computer BestNode may use, engines from the catalogue, and whether the
client connects at start and starts at login. A link `http://localhost:8357/#/setup?server=https://…` only fills in
the server's address; nothing is sent to it before *Sign in*.

The catalogue (`src/main/resources/catalogue/engines.yaml`, server ADR 0039) offers free engines pinned by URL,
SHA-256 and size: Stockfish 19 (GPL-3.0), Reckless 0.9.0 (AGPL-3.0), PlentyChess 8.0.0 (GPL-3.0) and Viridithas
20.0.0 (MIT). The client picks the fastest build its processor runs, downloads it at the user's click straight from
the project's release page, checks it, unpacks the program into `~/.bestnode/engines/<id>/<version>/`, writes it
into the settings and only then tests it with the measurement; a build that dies of an illegal instruction makes way
for the next. BestNode passes on no engine; each stays under its licence, linked on the Engines tab.

Downloads reach only `bestnode.catalogue.allowed-hosts` (default `github.com`, `objects.githubusercontent.com`,
`release-assets.githubusercontent.com`); a firewall must let the client reach them for the catalogue. A proxy is
taken from the Java system properties `https.proxyHost` and `https.proxyPort`.

- `bestnode.connect-at-start: <server id>` connects to that server after start, as Connect does.
- Start at login writes one entry: `~/.config/autostart/bestnode-client.desktop` (Linux),
  `~/Library/LaunchAgents/ch.fahsel.bestnode.client.plist` (macOS), or the value `BestNode client` under
  `HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run` (Windows). Only for a client started by its
  installer or AppImage. Headless Linux can use a systemd user unit instead:

  ```ini
  # ~/.config/systemd/user/bestnode-client.service, then: systemctl --user enable --now bestnode-client
  [Unit]
  Description=BestNode client
  [Service]
  ExecStart=/usr/bin/java -jar %h/bestnode/bestnode-client.jar --bestnode.ui.open-browser=false
  Restart=on-failure
  [Install]
  WantedBy=default.target
  ```

## Updates

The installed client keeps itself current (F25, server ADR 0041).

- **When it checks.** It fetches the signed `update.json` of the latest release (`bestnode.update.url`) at start, every 24 hours, and when a server refuses its protocol as too old.
- **What it accepts.** It only counts a manifest whose Ed25519 signature verifies with BestNode's update key, which is compiled into the client.
- **How it installs.** It downloads the newer jar to `~/.bestnode/app/<version>/` and checks it against the manifest's SHA-256. It then installs it once no game runs: it disconnects after the running games, and the installation's launcher starts the new version in the same JVM (client ADR 1005).
- **The safety net.** A new version that does not start, or does not sign in again within 2 minutes, is undone, and the previous one runs again.
- **Settings.** **Install updates automatically** on the General tab is on by default; with it off, the header offers **Update now**. `bestnode.update.check: false` switches checking off.
- **A new Java runtime.** A release that needs a newer runtime is not installed by itself; the client links the new installer. An AppImage replaces its own file instead, and the new version runs from the next start.
- **The plain jar.** It runs without the launcher, so it only shows new versions.

The release workflow signs `update.json` with the private half of the key (the secret `BESTNODE_UPDATE_KEY`) over its canonical form: `json.dumps(manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False)` without `signature`.

## Configuration

`src/main/resources/application.yml` holds the technical settings (UCI timeouts, the process environment,
the UI's address), overridden by environment variables or an `application-local.yml` next to the jar (ignored
by git). Never commit a token.

## Self-play

Configure one or two engines and switch self-play on, for example in `application-local.yml`:

```yaml
bestnode:
  engines:
    - name: stockfish
      command: /usr/bin/stockfish
      parallel: 6             # games at once, each its own process; empty: no cap of its own (F20)
      options:
        Threads: 1
        Hash: 256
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

The web UI writes this into the settings file; it can also be written by hand:

```yaml
bestnode:
  engines:
    - name: stockfish
      command: /usr/bin/stockfish
    - name: lc0
      enabled: false          # a disabled engine is neither announced nor started
      command: /opt/lc0/lc0
  servers:
    - id: homelab
      url: ws://bestnode.example.org/ws/client
      name: box-1             # enough on an open server
      # token: ...            # when the server's configuration has one for this client
  limits:
    announced:                # the first n engines are offered to the server; empty: all
    loaded:                   # engine processes running at once; empty: busy + 1
    busy:                     # engines searching or pondering at once; empty: physical cores / 2, 1 to 4
```

Run **one client per machine** with all its engines: the limits are what keep the engines of one machine from
sharing its CPU and memory during a game, and the server cannot see that two clients share a machine. Empty
limits are automatic: on a machine with 2 cores the client plays one game at a time (1 busy, 2 loaded), with
16 cores up to 4 (4 busy, 5 loaded); a value you set stays. Two of its engines may meet, but with pondering both
count as searching.

**Parallel games (F20).** An engine with `parallel` plays up to that many games at once, each in its own process
with the configured options, so 6 games with `Threads: 1` and `Hash: 256` use up to 6 search threads and 1.5 GB of
hash (twice the threads with pondering). The tournament's "games per engine" and `busy` cap it as well. The client
refuses settings whose search threads exceed the machine's hardware threads; the engines page shows the budget
and warns about hash above 75 % of the memory and `parallel` above `busy`.

> **Heat.** Parallel games keep many cores busy for hours. This produces a lot of heat. You are responsible for
> cooling that can carry this load continuously; BestNode does not watch temperatures.
 The server schedules within the limits and only enters a second
engine of a client in a tournament when the two can ever meet; the client answers an assignment beyond its
limits with `end`.

When you connect, the client describes its announced engines (the first `announced` enabled ones) one after
the other (handshake, options, quit), connects, signs in and waits for games. Changes to engines or limits
reach the server at the next connect; the UI offers to reconnect. For
each seat it starts a new engine process, builds every UCI line from the typed fields of the server's
messages, sends the engine's `info` at most every 100 ms and its `bestmove`, and quits the engine after
the game. A tournament's MultiPV and Ponder setting are set
as the engine's `MultiPV` and `Ponder` options when it has them, and with Ponder on the engine thinks on the
opponent's time (`go ponder`, then `ponderhit` or `stop`). When you disconnect, every engine is ended
and the client stays offline until you connect again. A `bestnode.server.url` of an older configuration is
taken over once as the server `default`.

The protocol module comes from Peter's Nexus (`http://truenas.lan.fahsel.ch:8081/repository/maven-public/`),
which needs no login but is reachable only in his LAN until the protocol is on Maven Central. Elsewhere, run
`./gradlew :bestnode-protocol:publishToMavenLocal` in the server repository and build with
`-Pbestnode.local-protocol`.

## License

[Apache License 2.0](LICENSE).
