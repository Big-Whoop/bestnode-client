/**
 * The D-Bus interfaces and types the client speaks on the session bus (F29, ADR 1008): the StatusNotifierItem it
 * exports as its tray icon, the {@code com.canonical.dbusmenu} menu that goes with it, the watcher it registers with,
 * and the desktop portal that opens the browser (ADR 1007). Declarations only; the calls are made in
 * {@code reactive}, on its threads.
 */
package ch.fahsel.bestnode.client.reactive.dbus;
