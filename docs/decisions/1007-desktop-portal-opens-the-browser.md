# 1007: On Linux the browser is opened through the XDG desktop portal

- **Status:** accepted
- **Date:** 2026-12-14
- **Decided by:** Claude, fixing a bug Peter reported (AppImage v0.9.3 on Linux)
- **Amended by:** [1008](1008-tray-icon.md): `DesktopPortal` speaks through dbus-java, which the tray icon brought;
  [1010](1010-window-with-the-link.md): when no browser opens, a window shows the address

## Context

The client opens its web UI in the default browser at start (F10, ADR 1003) and when a second start hands over
to the running one. It does so with Java's `java.awt.Desktop`. On Linux `Desktop` opens a browser only through
GTK, which the JDK loads at run time by its usual library name. The AppImage (F25) carries its own jlink
runtime, and on distributions where GTK is not on the default library path (NixOS, for example) or not
installed, `Desktop` reports that it cannot browse, so the AppImage logged "No browser can be opened on this
machine" on a desktop that has one. A JDK from the distribution, patched to find GTK, did not have the problem.

The usual fallback is to start `xdg-open`. The client starts no process outside the process executor and only
programs from its own configuration, so that would change a rule.

## Decision

- `LocalMachine.browse` tries `Desktop` first. When that cannot open the address on Linux, it asks the XDG
  desktop portal, `org.freedesktop.portal.OpenURI.OpenURI` on the session D-Bus, which every current desktop
  (GNOME, KDE, and the wlroots desktops with their portal) runs and which opens the user's default browser.
- The client speaks the few D-Bus messages it needs itself (`DesktopPortal`): it connects to the session bus's
  Unix socket, authenticates with SASL EXTERNAL from the socket's credentials, says Hello, subscribes to the
  request's Response signal and calls OpenURI with a handle token. No library and no process.
- The calls block and run on `LocalMachine`'s virtual threads (ADR 1002). The client waits for the request's
  response, at most 60 s, because the portal may first ask the user which application opens the address and
  ends a request whose sender has left the bus. Every failure, a timeout included, means "not opened"; none
  ends the client.
- When neither works the client logs the address, as before.

## Consequences

- The process rules stay as they are.
- A desktop without a portal (a bare window manager) and a bus on an abstract socket only still get no browser;
  the address is in the log, and the AppImage's user can open it by hand.
- The D-Bus code is small and covers only method calls with string arguments, their replies and that one
  signal; anything more belongs in a library and a new decision.
