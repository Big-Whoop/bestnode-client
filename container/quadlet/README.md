# The client as a systemd service with Podman (Quadlet)

Rootless, started by systemd, updated by `podman auto-update` (F31). Needs Podman 4.6 or newer.

```sh
mkdir -p ~/.config/containers/systemd
cp bestnode-client.container bestnode-client.volume ~/.config/containers/systemd/
systemctl --user daemon-reload
systemctl --user start bestnode-client
journalctl --user -u bestnode-client | grep "web UI"     # http://localhost:8357/?key=...
loginctl enable-linger "$USER"                           # keep running without a login
systemctl --user enable --now podman-auto-update.timer   # pull new images of the tag daily
```

CPU and memory limits (`--cpus`, `--memory`) need the `cpu` and `memory` controllers delegated to your user, which
systemd does by default on current distributions (`cat /sys/fs/cgroup/user.slice/user-$(id -u).slice/cgroup.controllers`).
