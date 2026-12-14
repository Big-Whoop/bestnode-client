package ch.fahsel.bestnode.client.reactive.dbus;

import java.util.List;
import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.annotations.DBusMemberName;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.messages.DBusSignal;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;

/** A menu over D-Bus, as the panels ask a StatusNotifierItem's {@code Menu} for it (libdbusmenu's protocol). */
@DBusInterfaceName("com.canonical.dbusmenu")
public interface DBusMenu extends DBusInterface {

	@DBusMemberName("GetLayout")
	MenuLayoutReply<UInt32, MenuLayout> getLayout(int parentId, int recursionDepth, List<String> propertyNames);

	@DBusMemberName("GetGroupProperties")
	List<MenuItemProperties> getGroupProperties(List<Integer> ids, List<String> propertyNames);

	@DBusMemberName("GetProperty")
	Variant<?> getProperty(int id, String name);

	@DBusMemberName("Event")
	void event(int id, String eventId, Variant<?> data, UInt32 timestamp);

	@DBusMemberName("EventGroup")
	List<Integer> eventGroup(List<MenuEvent> events);

	@DBusMemberName("AboutToShow")
	boolean aboutToShow(int id);

	@DBusMemberName("AboutToShowGroup")
	MenuIdsReply<List<Integer>, List<Integer>> aboutToShowGroup(List<Integer> ids);

	/** The layout changed below the parent; the panel asks for it again. */
	class LayoutUpdated extends DBusSignal {

		private final UInt32 revision;

		private final int parent;

		public LayoutUpdated(String path, UInt32 revision, int parent) throws DBusException {
			super(path, revision, parent);
			this.revision = revision;
			this.parent = parent;
		}

		public UInt32 revision() {
			return revision;
		}

		public int parent() {
			return parent;
		}
	}

	/** An item asks to be shown to the user. */
	class ItemActivationRequested extends DBusSignal {

		public ItemActivationRequested(String path, int id, UInt32 timestamp) throws DBusException {
			super(path, id, timestamp);
		}
	}
}
