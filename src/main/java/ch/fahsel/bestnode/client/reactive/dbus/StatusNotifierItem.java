package ch.fahsel.bestnode.client.reactive.dbus;

import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.annotations.DBusMemberName;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.messages.DBusSignal;

/** A tray icon as freedesktop.org's StatusNotifierItem specification has it; its properties come through Properties. */
@DBusInterfaceName("org.kde.StatusNotifierItem")
public interface StatusNotifierItem extends DBusInterface {

	@DBusMemberName("ContextMenu")
	void contextMenu(int x, int y);

	@DBusMemberName("Activate")
	void activate(int x, int y);

	@DBusMemberName("SecondaryActivate")
	void secondaryActivate(int x, int y);

	@DBusMemberName("Scroll")
	void scroll(int delta, String orientation);

	/** The title changed. */
	class NewTitle extends DBusSignal {

		public NewTitle(String path) throws DBusException {
			super(path);
		}
	}

	/** The icon changed. */
	class NewIcon extends DBusSignal {

		public NewIcon(String path) throws DBusException {
			super(path);
		}
	}

	/** The tooltip changed. */
	class NewToolTip extends DBusSignal {

		public NewToolTip(String path) throws DBusException {
			super(path);
		}
	}

	/** The status changed. */
	class NewStatus extends DBusSignal {

		private final String status;

		public NewStatus(String path, String status) throws DBusException {
			super(path, status);
			this.status = status;
		}

		public String status() {
			return status;
		}
	}
}
