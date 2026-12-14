package ch.fahsel.bestnode.client.reactive.dbus;

import java.util.Map;
import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.messages.DBusSignal;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;

/** A request the desktop portal is working on; it ends with one {@link Response}. */
@DBusInterfaceName("org.freedesktop.portal.Request")
public interface PortalRequest extends DBusInterface {

	/** The portal's answer: 0 done, 1 cancelled by the user, 2 failed otherwise. */
	class Response extends DBusSignal {

		private final UInt32 code;

		public Response(String path, UInt32 code, Map<String, Variant<?>> results) throws DBusException {
			super(path, code, results);
			this.code = code;
		}

		public long code() {
			return code.longValue();
		}
	}
}
