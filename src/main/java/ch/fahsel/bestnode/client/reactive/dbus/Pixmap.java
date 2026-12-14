package ch.fahsel.bestnode.client.reactive.dbus;

import org.freedesktop.dbus.Struct;
import org.freedesktop.dbus.annotations.Position;

/** A picture of the icon: width, height and ARGB32 pixels in network byte order, {@code (iiay)}. */
public final class Pixmap extends Struct {

	/** The D-Bus signature of a list of pixmaps. */
	public static final String LIST_SIGNATURE = "a(iiay)";

	@Position(0)
	private final int width;

	@Position(1)
	private final int height;

	@Position(2)
	private final byte[] data;

	public Pixmap(int width, int height, byte[] data) {
		this.width = width;
		this.height = height;
		this.data = data.clone();
	}

	public int width() {
		return width;
	}

	public int height() {
		return height;
	}

	public byte[] data() {
		return data.clone();
	}
}
