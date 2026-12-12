# 1003: The client has a web UI and listens for it

- **Status:** accepted
- **Date:** 2026-12-12
- **Decided by:** Peter, by approving the F10 spec (bestnode-server `docs/features/10-client-web-ui/spec.md`);
  binding beyond loopback with a start parameter asked for by Peter on 2026-12-12

## Context

Until F10 the client listened on no port and was set up by editing YAML. Peter wants to set it up and run it
from a browser: engines with their UCI options, servers, limits, connecting by hand. A web UI that can make the
client start programs is a target for every web page the user visits (cross-site requests, DNS rebinding) and,
when reachable from the network, for everyone on it.

## Decision

- The client serves a web UI and its JSON API on `bestnode.ui.address` (default `127.0.0.1`) and
  `bestnode.ui.port` (default 8357). Its own Reactor Netty server, started by `ui.UiServer` (a `Lifecycle`), serves
  router functions; Spring Boot starts no web server (`web-application-type: none`), and self-play starts none.
- Every request needs an allowed `Host`
  (loopback names, and beyond loopback the machine's names and addresses and `bestnode.ui.allowed-hosts`); and for
  a change an `Origin` of the UI itself and a JSON body. Bound beyond loopback, every request also needs the
  session cookie that only `GET /?key=<key>` hands out, with a key that is new at every start (32 random bytes)
  and is written, readable only by the user, next to the settings file; wrong keys are limited per address. On
  loopback there is no key (amended 2026-12-12, Peter: "Mach das Secret auf http://localhost:8357 weg"): every
  program and user of the machine can use the UI, web pages in the browser still cannot.
- Beyond loopback the UI is plain HTTP and is meant for a trusted network only; the client says so at WARN.
- The settings the UI edits live in one YAML file in the client's own property format, imported at startup and
  rewritten atomically, readable only by the user, on every save. The client still starts only programs from its
  settings.
- `LocalMachine` (ADR 1002) also lists folders, takes the start lock, reads and replaces files, finds the network
  addresses and opens the default browser.
- The client starts offline and connects only when the user says so; a disconnect is a cancel of the connection's
  subscription (`link.Connections`).
- An ArchUnit rule keeps everything that serves HTTP in `ch.fahsel.bestnode.client.ui`.

## Consequences

- "It never accepts a connection" in `CLAUDE.md` becomes "it accepts connections only for its web UI, from a
  browser on loopback, or one holding the start key beyond it".
- Whoever can read the traffic of a UI bound beyond loopback can take the key; TLS for the UI would be a later
  decision.
- A client restarted on a machine without a desktop needs someone to open its UI (SSH tunnel, or the address it
  logs) and connect.
