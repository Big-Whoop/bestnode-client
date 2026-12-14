package ch.fahsel.bestnode.client.tray;

import ch.fahsel.bestnode.client.link.ConnectionState;
import ch.fahsel.bestnode.client.reactive.TrayView;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.update.Updates;
import java.util.ArrayList;
import java.util.List;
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
	 * What the icon shows.
	 *
	 * @param connection where the connection stands
	 * @param games the games the client plays now
	 * @param update where the update stands
	 * @param settings the settings, for the servers' names and which one Connect connects to
	 */
	public static TrayView view(ConnectionState connection, int games, Updates.UpdateView update,
			ClientSettings settings) {
		String host = host(settings, connection.server());
		String status = status(connection, host);
		List<String> details = new ArrayList<>();
		if (games > 0) {
			details.add(games == 1 ? "1 game running" : games + " games running");
		}
		boolean updateReady = update.state() == Updates.State.READY && update.installable() && update.latest() != null;
		if (updateReady) {
			details.add("Update " + update.latest() + " ready");
		}
		String tooltip = TITLE + " – " + Character.toLowerCase(status.charAt(0)) + status.substring(1)
				+ (details.isEmpty() ? "" : "\n" + String.join(" · ", details));

		List<TrayView.Item> items = new ArrayList<>();
		String playing = games == 1 ? " · 1 game" : " · " + games + " games";
		items.add(new TrayView.Item(STATUS, status + (games > 0 ? playing : ""), false, false));
		items.add(TrayView.Item.SEPARATOR);
		items.add(new TrayView.Item(OPEN, "Open BestNode", true, true));
		if (connection.active()) {
			items.add(new TrayView.Item(DISCONNECT, "Disconnect", true, false));
		}
		else {
			connectTo(settings, connection).ifPresent(server -> items.add(new TrayView.Item(CONNECT,
					"Connect to " + host(settings, server.id()), true, false)));
		}
		if (updateReady) {
			items.add(new TrayView.Item(UPDATE, "Install update " + update.latest(), true, false));
		}
		items.add(TrayView.Item.SEPARATOR);
		items.add(new TrayView.Item(QUIT, "Quit BestNode", true, false));
		return new TrayView(TITLE, tooltip, items);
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

	private static String status(ConnectionState connection, String host) {
		return switch (connection.phase()) {
			case OFFLINE -> "Offline";
			case AUTHORIZING -> "Waiting for the approval in the browser";
			case CONNECTING -> "Connecting to " + host;
			case CONNECTED -> "Connected to " + host;
			case DISCONNECTING -> "Disconnecting from " + host + " after the running games";
			case REFUSED -> "Refused by " + host;
			case LOST -> "Connection to " + host + " lost";
			case RECONNECTING -> "Connection to " + host + " lost, reconnecting";
		};
	}

	/** The host name of the server's address, which says more than its id; the id when it is not configured. */
	private static String host(ClientSettings settings, String id) {
		if (id == null) {
			return "the server";
		}
		return settings.server(id).map(server -> server.url().getHost()).filter(name -> name != null && !name.isBlank())
			.orElse(id);
	}
}
