package ch.fahsel.bestnode.client.reactive.dbus;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.annotations.DBusMemberName;
import org.freedesktop.dbus.interfaces.DBusInterface;

/** The desktop's register of tray icons: an item registers here, the panels learn of it from here. */
@DBusInterfaceName("org.kde.StatusNotifierWatcher")
public interface StatusNotifierWatcher extends DBusInterface {

	/** The bus name under which the watcher is found. */
	String NAME = "org.kde.StatusNotifierWatcher";

	/** The path of the watcher's object. */
	String PATH = "/StatusNotifierWatcher";

	@DBusMemberName("RegisterStatusNotifierItem")
	void registerStatusNotifierItem(String service);

	@DBusMemberName("RegisterStatusNotifierHost")
	void registerStatusNotifierHost(String service);
}
