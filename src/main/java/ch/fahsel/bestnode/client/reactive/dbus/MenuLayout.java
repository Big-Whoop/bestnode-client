package ch.fahsel.bestnode.client.reactive.dbus;

import java.util.List;
import java.util.Map;
import org.freedesktop.dbus.Struct;
import org.freedesktop.dbus.annotations.Position;
import org.freedesktop.dbus.types.Variant;

/** A menu item with its properties and its children, each a variant of this same struct: {@code (ia{sv}av)}. */
public final class MenuLayout extends Struct {

	/** The D-Bus signature of a layout, which its children's variants name. */
	public static final String SIGNATURE = "(ia{sv}av)";

	@Position(0)
	private final int id;

	@Position(1)
	private final Map<String, Variant<?>> properties;

	@Position(2)
	private final List<Variant<?>> children;

	public MenuLayout(int id, Map<String, Variant<?>> properties, List<Variant<?>> children) {
		this.id = id;
		this.properties = properties;
		this.children = children;
	}

	public int id() {
		return id;
	}

	public Map<String, Variant<?>> properties() {
		return properties;
	}

	public List<Variant<?>> children() {
		return children;
	}
}
