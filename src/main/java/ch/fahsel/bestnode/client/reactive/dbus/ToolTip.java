package ch.fahsel.bestnode.client.reactive.dbus;

import java.util.List;
import org.freedesktop.dbus.Struct;
import org.freedesktop.dbus.annotations.Position;

/** A StatusNotifierItem's tooltip: icon name, icon pictures, title and text, {@code (sa(iiay)ss)}. */
public final class ToolTip extends Struct {

	/** The D-Bus signature of a tooltip. */
	public static final String SIGNATURE = "(sa(iiay)ss)";

	@Position(0)
	private final String iconName;

	@Position(1)
	private final List<Pixmap> iconPixmap;

	@Position(2)
	private final String title;

	@Position(3)
	private final String description;

	public ToolTip(String iconName, List<Pixmap> iconPixmap, String title, String description) {
		this.iconName = iconName;
		this.iconPixmap = iconPixmap;
		this.title = title;
		this.description = description;
	}

	public String iconName() {
		return iconName;
	}

	public List<Pixmap> iconPixmap() {
		return iconPixmap;
	}

	public String title() {
		return title;
	}

	public String description() {
		return description;
	}
}
