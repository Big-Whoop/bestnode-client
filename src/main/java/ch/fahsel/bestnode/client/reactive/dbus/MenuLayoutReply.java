package ch.fahsel.bestnode.client.reactive.dbus;

import org.freedesktop.dbus.Tuple;
import org.freedesktop.dbus.annotations.Position;

/**
 * What {@code GetLayout} returns: the revision and the layout.
 *
 * @param <R> the revision, {@code UInt32}
 * @param <L> the layout, {@link MenuLayout}
 */
public final class MenuLayoutReply<R, L> extends Tuple {

	@Position(0)
	private final R revision;

	@Position(1)
	private final L layout;

	public MenuLayoutReply(R revision, L layout) {
		this.revision = revision;
		this.layout = layout;
	}

	public R revision() {
		return revision;
	}

	public L layout() {
		return layout;
	}
}
