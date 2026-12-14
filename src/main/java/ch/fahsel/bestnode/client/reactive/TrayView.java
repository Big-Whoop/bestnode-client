package ch.fahsel.bestnode.client.reactive;

import java.util.List;

/**
 * What the client's tray icon shows (F29): its title, its tooltip and its menu.
 *
 * @param title the program's name, {@code BestNode}
 * @param tooltip one or two lines on what the client does
 * @param items the menu, from the top
 */
public record TrayView(String title, String tooltip, List<Item> items) {

	public TrayView {
		items = List.copyOf(items);
	}

	/**
	 * A line of the menu.
	 *
	 * @param id what a click on it reports, empty for a separator
	 * @param label its text
	 * @param enabled whether it can be clicked
	 * @param primary whether it is what a click on the icon does, shown in bold where the system does that
	 */
	public record Item(String id, String label, boolean enabled, boolean primary) {

		/** A line between groups of items. */
		public static final Item SEPARATOR = new Item("", "", false, false);

		/** Whether this is a separator. */
		public boolean separator() {
			return id.isEmpty();
		}
	}
}
