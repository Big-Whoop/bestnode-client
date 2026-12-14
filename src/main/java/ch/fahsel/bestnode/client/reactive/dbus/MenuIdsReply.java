package ch.fahsel.bestnode.client.reactive.dbus;

import org.freedesktop.dbus.Tuple;
import org.freedesktop.dbus.annotations.Position;

/**
 * What {@code AboutToShowGroup} returns: the items whose menus need an update, and the ids not found.
 *
 * @param <U> the ids that need an update
 * @param <E> the ids not found
 */
public final class MenuIdsReply<U, E> extends Tuple {

	@Position(0)
	private final U updatesNeeded;

	@Position(1)
	private final E idErrors;

	public MenuIdsReply(U updatesNeeded, E idErrors) {
		this.updatesNeeded = updatesNeeded;
		this.idErrors = idErrors;
	}

	public U updatesNeeded() {
		return updatesNeeded;
	}

	public E idErrors() {
		return idErrors;
	}
}
