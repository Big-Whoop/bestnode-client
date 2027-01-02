# BestNode client

BestNode runs tournaments between UCI chess engines. Every engine plays from its owner's machine, so
engine and hardware compete together: the best node wins. This client is the part that runs on that
machine. It starts the user's UCI engines locally, connects out to a BestNode server, and plays the games
the server assigns. It is set up and run from its own web UI in the browser.

The server, its web UI and the shared protocol live in
[bestnode-server](https://github.com/Big-Whoop/bestnode-server). A server's **Play with your engines** page
(`/play`) links the client's downloads for your system and opens the client's setup with that server filled in.

## Install

Download the file for your system from the
[latest release](https://github.com/Big-Whoop/bestnode-client/releases/latest). Each one brings its own Java
runtime; nothing else needs to be installed.

| System | File | |
|---|---|---|
| Windows 10/11, x64 | `BestNode-Client-<version>.msi` | installs for your user only, no administrator rights; Start menu group *BestNode*, desktop shortcut on request |
| macOS, Apple silicon | `BestNode-Client-<version>-arm64.dmg` | drag *BestNode-Client* into *Applications* |
| macOS, Intel | `BestNode-Client-<version>-x64.dmg` | |
| Linux, x86-64 | `BestNode-Client-<version>-x86_64.AppImage` | `chmod +x` and start it; no libfuse2 needed (without FUSE at all: `--appimage-extract-and-run`) |
| Linux, ARM64 | `BestNode-Client-<version>-aarch64.AppImage` | |
| Linux, portable | `BestNode-Client-<version>-linux-<arch>.tar.gz` | unpack and start `BestNode-Client/bin/BestNode-Client` |
| any, with Java 25 | `bestnode-client-<version>.jar` | `java -jar bestnode-client-<version>.jar`; does not update itself |

`SHA256SUMS` in the release lists the checksum of every file (`sha256sum -c SHA256SUMS --ignore-missing`).

**The installers are not signed yet.** Until they are (planned once the project is public):

- **Windows** SmartScreen says *Windows protected your PC*: click *More info*, then *Run anyway*.
- **macOS** says the app cannot be checked for malicious software: close the message, open *System Settings →
  Privacy & Security*, and click *Open Anyway* next to *BestNode-Client*; confirm once more.
- **Linux** has no such check.

### With Docker or Podman

For those who want the engines in a container, away from their files: images for amd64 and arm64 are at
`ghcr.io/big-whoop/bestnode-client`, with Stockfish's libraries in them (`libnuma1`, `libgomp1`). This is for Linux
with Docker or rootless Podman. On Windows and macOS the installers above stay the better choice: Docker Desktop
runs the engines in a virtual machine with less memory and fewer cores than the computer has.

```sh
mkdir bestnode-client && cd bestnode-client
curl -LO https://github.com/Big-Whoop/bestnode-client/releases/latest/download/compose.yaml
docker compose up -d                            # or: podman compose up -d
docker compose logs client | grep "web UI"      # http://localhost:8357/?key=...
```

Open that link once: it lets this browser in (the UI listens in the container's network, so it needs the key). Then
set the client up as on a desktop, or from the *Play with your engines* page of a BestNode server.

- **Engines:** from the catalogue (downloaded into the volume), or your own Linux builds for the machine's
  architecture: uncomment the `./engines:/engines:ro,z` line and add them on the *Engines* tab as `/engines/<file>`.
  An engine that needs a library the image lacks gets it from an image of your own:

  ```Dockerfile
  FROM ghcr.io/big-whoop/bestnode-client:latest
  USER root
  RUN apt-get update && apt-get install -y --no-install-recommends <library> && rm -rf /var/lib/apt/lists/*
  USER 10001
  ```
- **How much of the machine:** `cpus:` and `mem_limit:` in `compose.yaml`. The client takes the container for the
  machine: the Play tab's limits stay within it. When an engine takes more memory than there is, the kernel stops the
  engine, not the client (its engines have the highest `oom_score_adj`).
- **What runs:** user 10001, a read-only root file system, no capabilities, no new privileges; the UI's port only on
  `127.0.0.1`. Settings, engines and updates are in the volume `client` (`/home/bestnode/.bestnode`) and survive
  `docker compose down` and a new image. Another port: `BESTNODE_UI_PORT=8358` in `.env` (inside and outside the
  same, because the UI answers only to the port the browser uses). The UI from other machines: drop `127.0.0.1` in
  `ports:` and set `BESTNODE_UI_ALLOWED_HOSTS` to the name or address they reach this machine by; it then answers
  behind the key, over plain HTTP, so on trusted networks only.
- **No desktop:** no browser opens, no tray icon, no start at login (the container's `restart: unless-stopped` does
  that).
- **Podman as a systemd service:** `bestnode-client-quadlet.tar.gz` in the release, see its `README.md` (rootless,
  started at login or boot, updated by `podman auto-update`).
- **Updates:** `docker compose pull && docker compose up -d` for a new image. The client also updates itself into
  the volume between games, as on a desktop; a newer image always wins. `BESTNODE_UPDATE_CHECK: "false"` under
  `environment:` makes the image exactly what runs. The release's `compose.yaml` names its own version; `BESTNODE_VERSION` in
  `.env` chooses another tag: `latest`, or a version to stay on (`0.11.0`, `0.11`, `0`).
- **Check the image:** it is signed with [cosign](https://docs.sigstore.dev/cosign/) by the release workflow and
  carries an SBOM and its provenance:

  ```sh
  cosign verify ghcr.io/big-whoop/bestnode-client:latest \
    --certificate-identity-regexp '^https://github.com/Big-Whoop/bestnode-client/\.github/workflows/release\.yml@refs/(heads/main|tags/v[0-9.]+)$' \
    --certificate-oidc-issuer https://token.actions.githubusercontent.com
  ```

  `container/Containerfile` is all there is to it: `docker build -f container/Containerfile <folder>` with
  `bestnode-client.jar` and `bestnode-launcher.jar` in the folder.

### First start

The client opens your browser on its web UI, `http://localhost:8357`, and with no settings yet on the **setup
wizard**:

1. **Server.** The server's address (filled in when you came from its `/play` page) and a name for this computer,
   then *Sign in*: the client shows a code and a link to the server, where you, signed in to your account there,
   approve this computer with that code.
2. **This computer.** How much of the machine BestNode may use: three choices that set the hard limits (threads,
   memory, the share for auto-joined tournaments); they can be changed later on the Play tab.
3. **Engines.** Free engines from the catalogue (below), downloaded in the build that fits your processor, checked,
   tested and measured. Engines you already have are added later on the Engines tab.
4. **Play.** Whether engines join matching tournaments by themselves, whether the client connects at start,
   whether it starts when you log in and whether it installs updates by itself.

When no browser can be opened (at start or from the tray icon's menu), a small window shows the web UI's address
with a *Copy link* button: paste it into a browser. Without a display the address is in the log.

*General → Run setup again* opens the wizard later; it removes nothing. Closing the browser tab does not stop the
client: start it again to get the tab back (a second start opens the running client and exits), and stop it with
*Quit client* in the header, which asks first while games are running.

### The tray icon

While the client runs, the BestNode icon sits in the notification area (Windows), the menu bar (macOS; the client
has no Dock icon) or the panel (Linux). Its tooltip and the first line of its menu show the connection and the
running games; the menu has **Open BestNode** (also a left click on Windows), **Connect** or **Disconnect**,
**Install update** when one is ready, and **Quit BestNode**. While games run, Disconnect and Quit open the web UI's
dialog that asks first (F29).

- **Windows** may put a new icon into the overflow behind the arrow at first; drag it next to the clock to keep it
  in view.
- **Linux** shows it through StatusNotifierItem over the session D-Bus, without GTK: KDE, Ubuntu, Cinnamon, XFCE and
  the bars of Sway and Hyprland (e.g. Waybar's tray) show it. Vanilla GNOME (e.g. Fedora) needs the AppIndicator
  extension; without a panel that shows such icons the client runs as before, and the icon appears once one does.
  AppImages up to 0.11.0 lacked a part of Java that D-Bus needs, so neither the icon nor the browser worked there: an
  update of the client inside does not fix that, install the current AppImage.
- **Off.** *General → Show the BestNode icon* switches it off, `bestnode.tray.enabled: false` from the start.

### Where it keeps its files

Everything is in `.bestnode` in your home folder (`%USERPROFILE%\.bestnode` on Windows):

| | |
|---|---|
| `client.yaml` | the settings the web UI writes: engines, servers, limits; may hold tokens and is readable only by you |
| `engines/<id>/<version>/` | engines downloaded from the catalogue |
| `app/` | downloaded client updates and which version runs |
| `ui-key` | the address of the running web UI, with its key when the UI listens beyond this machine (below) |
| `ui-session` | beyond this machine only: the secret of the cookie the remembered browsers hold (below); readable only by you |

### Uninstall

Remove the program as usual for your system (Windows: *Settings → Apps*; macOS: move *BestNode-Client* from
*Applications* to the bin; Linux: delete the AppImage). Switch *start at login* off before, or delete its entry
(see [Start at login](#start-at-login)). Delete `.bestnode` in your home folder to remove settings, downloaded
engines and updates as well.

## Updates

The installed client keeps itself current (F25, server ADR 0041).

- **When it checks.** It fetches the signed `update.json` of the latest release (`bestnode.update.url`) at start,
  every 24 hours, and when a server refuses its protocol as too old.
- **What it accepts.** It only counts a manifest whose Ed25519 signature verifies with BestNode's update key, which
  is compiled into the client.
- **How it installs.** It downloads the newer jar to `~/.bestnode/app/<version>/` and checks it against the
  manifest's SHA-256. It then installs it once no game runs: it disconnects after the running games, and the
  installation's launcher starts the new version in the same JVM (client ADR 1005).
- **The safety net.** A new version that does not start, or does not sign in again within 2 minutes, is undone, and
  the previous one runs again; disconnecting it yourself meanwhile does not undo it. *General → Use previous version*
  steps back by hand.
- **Settings.** **Install updates automatically** on the General tab is on by default; with it off, the header
  offers **Update now**. `bestnode.update.check: false` switches checking off.
- **A new Java runtime.** A release that needs a newer runtime is not installed by itself; the client links the new
  installer. An AppImage with automatic updates on replaces its own file instead, and the new version runs from the
  next start.
- **The plain jar.** It runs without the launcher, so it only shows new versions.
- **The name without a space.** Older installers named the program *BestNode Client*, now it is *BestNode-Client*.
  Installing a newer installer on Windows replaces the old one; on macOS move the old *BestNode Client* to the bin.
  A start-at-login entry that still names the removed program starts the new one from its first start.

How a release is made and signed: [`docs/releasing.md`](docs/releasing.md).

## Using the web UI

- **Status** shows the connection, the running games, the load against the limits and the log.
- **Engines**: add, edit, enable, disable and remove engines. Pick the UCI executable with the file selector; the
  client reads the engine's options and shows a form built from what the engine reports (only values that differ
  from the engine's defaults are saved; `MultiPV`, `Ponder` and `UCI_ShowWDL` are set by the tournament). An engine
  is shown by its UCI `id name` unless you give it another display name (F23). Catalogue engines are installed and
  updated here as well.
- **Play**: the hard limits of the machine (threads, memory, the auto-join share) and, per engine, the auto-join
  criteria: variants, time per side as base + 40 × increment, MultiPV, pondering, formats, games, whose tournaments
  (F21, F22). When a tournament with auto-join starts on a connected server and has a free slot, the server may enter
  the engine. The client measures an engine's footprint (a 3 s search) when the engine is added or enabled, when its
  command or options change; *Measure all again* measures every enabled engine anew, also one written into the
  settings file by hand. An engine is announced to a server only once measured.
- **Servers**: add the servers you play for, sign in, choose the one to connect to at start, and connect.
- **General**: updates, *Run setup again*, start at login and the tray icon.

While the client is connected, the engines and limits are locked; disconnect to change them. Disconnecting while
games run asks whether to wait for them (new games are refused) or to leave now (the games are lost).

**Connections.** The client connects at start only with `bestnode.connect-at-start` (set by the wizard or on
Servers); otherwise when you press *Connect*. Once a connection is signed in, the client reconnects by itself when it
is lost (at once, then from 1 s doubling to 30 s; also when the server was silent for 20 s), but not after a refusal or an incompatible protocol, and
*Disconnect* stops it. Engines are kept across a lost connection (F12): a searching engine searches on, its
`bestmove` is sent as soon as the server assigns the seat again, and a seat not assigned again within 30 s
(`bestnode.reassign-timeout`) is ended with its engine.

**Protection.** The UI can make the client start programs. By default it listens on `127.0.0.1` only and needs no
key: anything running on this machine can use it, but web pages in the browser cannot (requests with a foreign
`Host` or `Origin`, or changes that are not JSON, are refused).

**Another machine's browser.** On a machine without a desktop, either tunnel (`ssh -L 8357:localhost:8357 host`,
then open `http://localhost:8357`) or start the client with `--bestnode.ui.address=0.0.0.0`: the UI then answers to
the machine's host name and addresses (and the names in `bestnode.ui.allowed-hosts`), and it needs a key: each start
creates one, logs one address with it per interface and writes it to `ui-key` next to the settings file; the browser
that opens such an address gets a cookie, and 10 wrong keys within a minute lock an address out for a minute. The
client remembers a browser it let in across restarts (the cookie's secret is in `ui-session` next to the settings
file), until the browser has not opened the UI for 400 days or *Forget other browsers* on the General tab (or
deleting `ui-session` and restarting) forgets it; an address with an earlier start's key still opens the UI in a
remembered browser. A new `bestnode.ui.port` forgets them too: the cookie is per port. It is plain HTTP: whoever can read the traffic can take the key, so use this only in a trusted network (home
LAN, VPN).

## The engine catalogue

The catalogue (`src/main/resources/catalogue/engines.yaml`, server ADR 0039) offers free engines pinned by URL,
SHA-256 and size: Stockfish 19 (GPL-3.0), Reckless 0.9.0 (AGPL-3.0), PlentyChess 8.0.0 (GPL-3.0) and Viridithas
20.0.0 (MIT). The client picks the fastest build its processor runs, downloads it at the user's click straight from
the project's release page, checks it, unpacks the program into `~/.bestnode/engines/<id>/<version>/`, writes it
into the settings and only then tests it with the measurement; a build that dies of an illegal instruction makes way
for the next. BestNode passes on no engine; each stays under its licence, linked on the Engines tab.

Downloads reach only `bestnode.catalogue.allowed-hosts` (default `github.com`, `objects.githubusercontent.com`,
`release-assets.githubusercontent.com`); a firewall must let the client reach them for the catalogue and for updates.
A proxy is taken from the Java system properties `https.proxyHost` and `https.proxyPort`.

A change to the catalogue is a pull request; CI then runs `./gradlew catalogueCheck`, which downloads every Linux
build of the runner's architecture and asks each one it can run for its `id name`.

## Start at login

*Start at login* (wizard or General) writes one entry: `~/.config/autostart/bestnode-client.desktop` (Linux),
`~/Library/LaunchAgents/ch.fahsel.bestnode.client.plist` (macOS), or the value `BestNode client` under
`HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run` (Windows). It is offered only for a client started
by its installer or AppImage. Headless Linux can use a systemd user unit instead:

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

## Configuration

The web UI writes `~/.bestnode/client.yaml` (`--bestnode.settings-file=...` to put it elsewhere). It uses the
client's property names, so it can also be edited by hand while the client is not running; the UI rewrites it on
every save and does not keep comments. Settings for engines, servers or limits in a profile file
(`application-<profile>.yml`) win over it, so keep them there or in the file.

```yaml
bestnode:
  engines:
    - name: stockfish         # the engine's key, never changed once added
      display-name:           # empty: shown by its UCI id name (F23)
      command: /usr/bin/stockfish
      options:
        Threads: 1
        Hash: 256
        "[Skill Level]": 20   # names with spaces or underscores go in brackets
    - name: lc0
      enabled: false          # a disabled engine is neither announced nor started
      command: /opt/lc0/lc0
  servers:
    - id: homelab
      url: wss://bestnode.example.org/ws/client
      name: ryzen             # this computer's name on the server
      # token: ...            # written by Sign in; never commit it
  connect-at-start: homelab   # empty: connect only when asked
  limits:
    threads: 16               # search threads of all games together; empty: the physical cores
    memory-gb: 64             # memory of all engine processes together; empty: 75 % of the memory, at most all but 1 GB
    auto-join-percent: 25     # share of both for auto-joined tournaments; empty: 50
    announced:                # the first n measured engines are offered to the server; empty: all
```

A server whose site moved for good answers its old address with a permanent redirect (301 or 308); before it
connects, the client asks its address once over https and, when the redirect stays within the same site and keeps
TLS (say `www.bestnode.org` to `play.bestnode.org`), connects to the new address and writes it to the settings. Any
other redirect is not followed, since the client sends its token to the server it connects to.

Run **one client per machine** with all its engines: the limits are what keep the engines of one machine from
sharing its CPU and memory, and the server cannot see that two clients share a machine. The client measures each
engine's footprint (threads and memory of one game) and starts a game only when it fits within the limits; the
server schedules with the same numbers, so an engine may play several games at once when they fit. Settings of
older versions (`limits.loaded`, `limits.busy`, `parallel` per engine) are ignored with a warning.

> **Heat.** Engines can keep many cores busy for hours. This produces a lot of heat. You are responsible for
> cooling that can carry this load continuously; BestNode does not watch temperatures.

Further settings, all with defaults that need no change:

| Property | Default | |
|---|---|---|
| `bestnode.settings-file` | `~/.bestnode/client.yaml` | the file the UI writes |
| `bestnode.ui.port` | `8357` | |
| `bestnode.ui.address` | `127.0.0.1` | `0.0.0.0` for a browser on another machine |
| `bestnode.ui.open-browser` | `true` | without a desktop the client only logs the address |
| `bestnode.ui.allowed-hosts` | none | further host names beyond loopback |
| `bestnode.catalogue.allowed-hosts` | GitHub's release hosts | where catalogue and update downloads may go |
| `bestnode.update.check` | `true` | `false`: never look for updates |
| `bestnode.tray.enabled` | `true` | `false`: no tray icon (the General tab switches it too) |
| `bestnode.reassign-timeout` | `30s` | how long an engine waits for its seat after a lost connection |
| `bestnode.link.silence-timeout` | `20s` | how long the server, which pings every 5 s, may be silent before the client reconnects |
| `bestnode.held-reassign-timeout` | `5m` | the same for a game the server holds, for example while it updates |

`src/main/resources/application.yml` holds the technical settings (UCI timeouts, the process environment); they
can be overridden by command-line arguments (`--bestnode.ui.port=8358`), environment variables
(`BESTNODE_UI_PORT=8358`) or a file of your own passed with
`--spring.config.additional-location=file:application-local.yml`. Engine processes do not inherit the
client's `BESTNODE_*` environment variables.

## How it plays

When you connect, the client describes its announced engines (handshake, options, quit), connects, signs in and
waits for games. For each game it starts a new engine process, builds every UCI line from the typed fields of the
server's messages, sends the engine's `info` at most every 100 ms and its `bestmove`, and quits the engine after the
game. A tournament's MultiPV and Ponder setting are set as the engine's `MultiPV` and `Ponder` options when it has
them, and with Ponder on the engine thinks on the opponent's time (`go ponder`, then `ponderhit` or `stop`). It
never runs anything the server sends as text and starts only programs from its own configuration. When you
disconnect, every engine is ended and the client stays offline until you connect again.

## Self-play

Without a server, one game between one or two configured engines, for example in a file `application-local.yml`:

```yaml
bestnode:
  engines:
    - name: stockfish
      command: /usr/bin/stockfish
      options:
        Threads: 1
        Hash: 64
  selfplay:
    enabled: true
    white: stockfish
    black: stockfish          # the same engine twice runs as two processes
    time: 60s
    increment: 1s
    pgn-directory: games
```

```sh
java -jar bestnode-client.jar --spring.config.additional-location=file:application-local.yml
```

The client checks the options against what the engine reports, plays one game with a clock, writes it as
PGN into `games/` and exits with 0, or with 1 when the game could not be played. Engine output is logged at
DEBUG under `ch.fahsel.bestnode.client.process.output.<executable>`.

## Build

Java 25 and the Gradle wrapper (Kotlin DSL):

```sh
./gradlew build
```

The build needs the protocol module `ch.fahsel.bestnode:bestnode-protocol`. It comes from Peter's Nexus
(`http://truenas.lan.fahsel.ch:8081/repository/maven-public/`), which is reachable only in his LAN until the
protocol is on Maven Central (F08). Elsewhere, run `./gradlew :bestnode-protocol:publishToMavenLocal` in a
checkout of [bestnode-server](https://github.com/Big-Whoop/bestnode-server) at the version in
`gradle/libs.versions.toml`, and build with `-Pbestnode.local-protocol`.

The working rules (Reactor only, nothing blocks, what may start processes or use the network) are in
[`CLAUDE.md`](CLAUDE.md) and checked by ArchUnit; the client's decisions are in
[`docs/decisions/`](docs/decisions/README.md), the shared ones and the feature specs in the server repository.

## License

[Apache License 2.0](LICENSE). Engines from the catalogue keep their own licences.
