# 1010: A window shows the web UI's address when no browser opens; the AppImage's runtime has what D-Bus needs

- **Status:** accepted
- **Date:** 2026-12-16
- **Decided by:** Peter ("if neither works, it has to open a window with the link"), fixing the browser and the tray
  icon on his KDE desktop
- **Amends:** [1007](1007-desktop-portal-opens-the-browser.md) (when neither `Desktop` nor the portal opens a browser
  the address is shown in a window, not only logged), [1008](1008-tray-icon.md) (AWT on Linux too, for that window;
  the launcher prepares AWT on every desktop)

## Context

On Peter's KDE desktop the AppImage opened no browser and showed no tray icon. Both go through dbus-java on Linux
(ADR 1008). dbus-java logs in to the session bus with SASL EXTERNAL and reads the user's id for it with
`com.sun.security.auth.module.UnixSystem`, from the JDK module `jdk.security.auth`. The release's jlink runtime did
not have that module, so every connection failed with a `NoClassDefFoundError`: an error, not an exception, which the
code did not catch, so the tray icon was gone and the portal was never asked. A JDK with every module, as in the tests
and in a jar run by hand, does not show it.

Even with D-Bus working, a desktop can have neither a browser the client can open nor a panel that shows the icon
(a bare window manager, a desktop without a portal). The address in the log is then the only way in, and a user who
started the AppImage from the file manager sees no log.

## Decision

- The release's runtime has `jdk.security.auth`. `ReleaseModulesTests` checks that `MODULES` in `release.yml` has
  every module dbus-java loads by name (`DBusRuntime.MODULES`).
- The tray icon and the portal catch a `LinkageError` while connecting and log that the package's runtime lacks what
  D-Bus needs, so that an old AppImage running a newer client jar says what to do.
- When no browser can be opened, at start or from the tray icon's menu, the client shows a small Swing window with the
  address, a *Copy link* and a *Close* button (`LinkWindow`, through `LocalMachine.showLink`). One window at a time;
  closing it does not stop the client; the client disposes it when it closes. Where no display is (headless, a
  container, Linux without `DISPLAY` or `WAYLAND_DISPLAY`) or AWT cannot be loaded, the address is logged as before.
- AWT is used on Linux for this window, as `Desktop` already did. The launcher therefore touches AWT first on every
  desktop, not only on Windows and macOS, so that AWT's app context keeps the launcher's class loader (ADR 1005).
- `LinkWindow` hands its work to AWT's event thread with `EventQueue.invokeLater`, so it is a `@SchedulerWrapper`, as
  `AwtTray` is (ADR 1008). A show still queued when the subscriber cancels or the client closes creates no window.
- The window uses Swing's default look (the system look would need GTK on Linux) and no colours of its own: the
  palette rule is about the web UI.

## Consequences

- An AppImage up to 0.11.0 keeps its old runtime when the client updates itself: the tray icon and the portal work
  only once the user installs a current AppImage. The log says so.
- The client starts no process for any of this: no `xdg-open`, no `zenity` or `kdialog`.
- On a Linux system whose runtime cannot load AWT's X libraries the window is not shown either; the log still has the
  address.
