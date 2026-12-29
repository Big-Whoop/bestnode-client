# Decisions of the client

The decisions that span both repositories are in
[bestnode-server/docs/decisions](https://github.com/Big-Whoop/bestnode-server/tree/main/docs/decisions).
This folder holds the ones that concern only the client, one file each, `NNNN-title.md`, numbered from 1001
so they never collide with the server's.

| ADR | Title | Status |
|---|---|---|
| [1001](1001-process-executor-from-pius.md) | The process executor comes from PIUS | accepted |
| [1002](1002-local-machine-wrapper.md) | Files and the host name go through `LocalMachine` | accepted |
| [1003](1003-web-ui-on-the-client.md) | The client has a web UI and listens for it | accepted |
| [1004](1004-web-ui-palette-from-the-server.md) | The web UI takes the server's palette | accepted, amended by server 0036 |
| [1005](1005-launcher-is-its-own-program.md) | The update launcher is a small program of its own | accepted |
| [1006](1006-system-resolver-for-host-names.md) | Host names are resolved by the operating system, through `LocalMachine` | accepted |
| [1007](1007-desktop-portal-opens-the-browser.md) | On Linux the browser is opened through the XDG desktop portal | accepted |
| [1008](1008-tray-icon.md) | The tray icon: AWT on Windows and macOS, a StatusNotifierItem over D-Bus on Linux | accepted |
| [1009](1009-container-mode.md) | In a container the client knows it, and the container is the machine | accepted |
| [1010](1010-window-with-the-link.md) | A window shows the web UI's address when no browser opens; the AppImage's runtime has what D-Bus needs | accepted |
| [1011](1011-engine-output-on-platform-threads.md) | An engine's output is read on a platform thread | accepted |
