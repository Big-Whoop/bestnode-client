# 1008: The tray icon: AWT on Windows and macOS, a StatusNotifierItem over D-Bus on Linux

- **Status:** accepted
- **Date:** 2026-12-14
- **Decided by:** Peter, merging the F29 spec ([bestnode-server PR 106](https://github.com/Big-Whoop/bestnode-server/pull/106)) with its recommendations
- **Amends:** [1007](1007-desktop-portal-opens-the-browser.md) (its last consequence: more D-Bus belongs in a library;
  the portal now speaks through it), [1005](1005-launcher-is-its-own-program.md) (the launcher prepares AWT on Windows and macOS)
- **Amended by:** [1010](1010-window-with-the-link.md) (the release runtime needs `jdk.security.auth`; AWT on Linux for
  the window with the link)

## Context

F29 gives the installed client an icon in the Windows notification area, the Linux panel and the macOS menu bar, with
a tooltip and a small menu. Java's `java.awt.SystemTray` does this well on Windows (Shell_NotifyIcon) and macOS
(an NSStatusItem). On Linux it speaks the old XEmbed tray protocol: X11 only, not Wayland, dropped by GNOME, shown by
KDE only through a proxy, and AWT on Linux needs desktop libraries that the AppImage's runtime does not find on every
distribution (the reason for 1007). Current Linux panels (KDE, Ubuntu's GNOME, Cinnamon, XFCE, Waybar) show
StatusNotifierItems: an object on the session D-Bus with properties and signals, and a `com.canonical.dbusmenu`
object for its menu. Exporting those needs variants, structs, nested arrays, properties and signals, far beyond the
two method calls `DesktopPortal` writes by hand.

The client's rules allow thread hand-offs only in classes annotated `@SchedulerWrapper`, and annotating another
class takes an ADR. AWT wants its components touched on its event thread, and a D-Bus library answers the panel's
calls on its own threads.

## Decision

- Windows and macOS: `reactive.AwtTray`, a `@SchedulerWrapper`, shows a `TrayIcon` with a `PopupMenu` through
  `java.awt.SystemTray`. Every AWT call goes to the event thread with `EventQueue.invokeLater`; the menu's clicks come
  back through a sink. On macOS the installer's launcher runs with `-Dapple.awt.UIElement=true`: BestNode lives in the
  menu bar only, without a Dock icon whose Quit would bypass the client's shutdown.
- Linux: `reactive.StatusNotifier`, a `@SchedulerWrapper`, exports `/StatusNotifierItem` (`org.kde.StatusNotifierItem`)
  and `/MenuBar` (`com.canonical.dbusmenu`) on the session bus under `org.kde.StatusNotifierItem-<pid>-1`, registers
  with `org.kde.StatusNotifierWatcher`, and registers again whenever the watcher's name gets a new owner. AWT is not
  used for the tray on Linux, not even its image classes (they load the desktop libraries too): the icon's PNGs are
  decoded by a few lines of plain Java (`reactive.TrayImages`). Connecting, exporting and calling block and run on its
  virtual threads.
- The D-Bus library is **dbus-java** 5.2.2 (`dbus-java-core` and `dbus-java-transport-native-unixsocket`, MIT): pure
  Java over the JDK's Unix domain sockets, no native code. It reads the peer's user through `jdk.net`, which the
  installers' jlink runtime gets. Its receiving threads are the library's own, like Netty's; what they hand in goes
  into sinks inside the wrapper.
- The interfaces and types it exports or calls are declared in `reactive.dbus`, declarations only.
- `reactive.TrayIcons` picks the one for the system; `tray.Tray`, a `Lifecycle`, shows it once the web UI listens and
  while the settings want it (`bestnode.tray.enabled`, the General tab), and acts on its clicks.
- Both wrappers remove the icon and close the D-Bus connection when the subscription ends and, at the latest, when the
  context closes, before the update launcher (1005) switches to another version: AWT's classes and the bus outlive a
  client version, and must not keep its classes or show two icons.

## Consequences

- Two more classes may hand off threads; the rules are otherwise unchanged, and no process is started.
- A desktop without a status notifier host (GNOME without the AppIndicator extension, a bare window manager) shows no
  icon; the client logs one INFO line and runs as before, and shows the icon once a host appears.
- `DesktopPortal` (1007) speaks through dbus-java too, so that one D-Bus code remains; its hand-written marshalling is
  gone.
- AWT's app context and event thread keep the context class loader of the thread that first touches AWT. On Windows
  and macOS the update launcher touches it first, under its own loader, so that no client version's loader is kept.
- The tests run the StatusNotifier against dbus-java's embedded bus daemon with a fake watcher and panel; AWT's tray
  is seen in CI's `tray` job, which starts the client on GitHub's Windows and macOS runners whenever the tray code
  changes and keeps a screenshot.
