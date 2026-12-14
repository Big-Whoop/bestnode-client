package ch.fahsel.bestnode.client.reactive.dbus;

import java.util.Map;
import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.annotations.DBusMemberName;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.types.Variant;

/** The XDG desktop portal's way to open an address with the desktop's own handler (client ADR 1007). */
@DBusInterfaceName("org.freedesktop.portal.OpenURI")
public interface OpenUri extends DBusInterface {

	/** The bus name of the desktop portal. */
	String NAME = "org.freedesktop.portal.Desktop";

	/** The path of the portal's object. */
	String PATH = "/org/freedesktop/portal/desktop";

	/** Asks to open the address; the answer comes as the returned request's {@link PortalRequest.Response}. */
	@DBusMemberName("OpenURI")
	DBusPath openUri(String parentWindow, String uri, Map<String, Variant<?>> options);
}
