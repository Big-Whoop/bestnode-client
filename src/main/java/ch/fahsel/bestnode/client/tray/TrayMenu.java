package ch.fahsel.bestnode.client.tray;

import ch.fahsel.bestnode.client.i18n.Messages;
import ch.fahsel.bestnode.client.i18n.Text;
import ch.fahsel.bestnode.client.link.ConnectionState;
import ch.fahsel.bestnode.client.reactive.TrayView;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.update.Updates;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** The tray icon's tooltip and menu for a state of the client (F29): what it shows, not what it does. */
public final class TrayMenu {

	static final String STATUS = "status";

	static final String OPEN = "open";

	static final String CONNECT = "connect";

	static final String DISCONNECT = "disconnect";

	static final String UPDATE = "update";

	static final String QUIT = "quit";

	private static final String TITLE = "BestNode";

	private TrayMenu() {
	}

	/**
	 * What the icon shows, in the language of the settings, else in the system's (F48).
	 *
	 * @param connection where the connection stands
	 * @param games the games the client plays now
	 * @param update where the update stands
	 * @param settings the settings, for the servers' names, which one Connect connects to and the language
	 */
	public static TrayView view(ConnectionState connection, int games, Updates.UpdateView update,
			ClientSettings settings) {
		return view(connection, games, update, settings,
				Messages.BUNDLED.choose(settings.language(), List.of(Locale.getDefault())));
	}

	/** What the icon shows in a language (F48). */
	static TrayView view(ConnectionState connection, int games, Updates.UpdateView update, ClientSettings settings,
			String language) {
		String host = host(settings, connection.server(), language);
		String phase = connection.phase().name().toLowerCase(Locale.ROOT);
		String status = text(language, "client.tray.status." + phase, "host", host);
		List<String> details = new ArrayList<>();
		if (games > 0) {
			details.add(games == 1 ? text(language, "client.tray.runningOne")
					: text(language, "client.tray.runningMany", "count", games));
		}
		boolean updateReady = update.state() == Updates.State.READY && update.installable() && update.latest() != null;
		if (updateReady) {
			details.add(text(language, "client.tray.updateReady", "version", update.latest()));
		}
		String tooltip = text(language, "client.tray.tooltip." + phase, "host", host)
				+ (details.isEmpty() ? "" : "\n" + String.join(" · ", details));

		List<TrayView.Item> items = new ArrayList<>();
		String shown = games == 0 ? status : games == 1 ? text(language, "client.tray.playingOne", "status", status)
				: text(language, "client.tray.playingMany", "status", status, "count", games);
		items.add(new TrayView.Item(STATUS, shown, false, false));
		items.add(TrayView.Item.SEPARATOR);
		items.add(new TrayView.Item(OPEN, text(language, "client.tray.open"), true, true));
		if (connection.active()) {
			items.add(new TrayView.Item(DISCONNECT, text(language, "client.tray.disconnect"), true, false));
		}
		else {
			connectTo(settings, connection).ifPresent(server -> items.add(new TrayView.Item(CONNECT,
					text(language, "client.tray.connectTo", "host", host(settings, server.id(), language)), true,
					false)));
		}
		if (updateReady) {
			items.add(new TrayView.Item(UPDATE, text(language, "client.tray.install", "version", update.latest()), true,
					false));
		}
		items.add(TrayView.Item.SEPARATOR);
		items.add(new TrayView.Item(QUIT, text(language, "client.tray.quit"), true, false));
		return new TrayView(TITLE, tooltip, items);
	}

	private static String text(String language, String key, Object... pairs) {
		return Text.of(key, pairs).in(language);
	}

	/**
	 * The server Connect connects to: the one connected at start, else the last one, else the only one; none when
	 * that does not tell (the web UI then has a Connect button per server).
	 */
	static Optional<ServersProperties.Server> connectTo(ClientSettings settings, ConnectionState connection) {
		if (settings.connectAtStart() != null) {
			return settings.server(settings.connectAtStart());
		}
		if (connection.server() != null && settings.server(connection.server()).isPresent()) {
			return settings.server(connection.server());
		}
		return settings.servers().size() == 1 ? Optional.of(settings.servers().getFirst()) : Optional.empty();
	}

	/** The host name of the server's address, which says more than its id; the id when it is not configured. */
	private static String host(ClientSettings settings, String id, String language) {
		if (id == null) {
			return text(language, "client.tray.theServer");
		}
		return settings.server(id).map(server -> server.url().getHost()).filter(name -> name != null && !name.isBlank())
			.orElse(id);
	}
}
