package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.protocol.Maintenance;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;

/**
 * What a server told this client of its scheduled update (F27, server ADR 0046), as the client keeps it, also across
 * its own update and a restart: the update at {@code at}, the client version it needs and when to connect again.
 *
 * @param server the id of the server that sent it
 * @param phase scheduled, free or update; a cancelled update is no notice
 * @param at T, when the server updates
 * @param client the client version the server needs from T, or {@code null}
 * @param reconnectAt T + 2 min: the client does not connect to this server between T and this moment
 */
public record MaintenanceNotice(String server, Maintenance.Phase phase, Instant at, String client,
		Instant reconnectAt) {

	/** The notice of a message, empty for a cancelled update. */
	static Optional<MaintenanceNotice> of(String server, Maintenance message) {
		if (message.phase() == null || message.phase() == Maintenance.Phase.CANCELLED || message.at() == null
				|| message.reconnectAt() == null) {
			return Optional.empty();
		}
		return Optional.of(new MaintenanceNotice(server, message.phase(), message.at(), message.client(),
				message.reconnectAt()));
	}

	/**
	 * Whether a connect to this server waits now: from T (or the server's {@code update}) until {@code reconnectAt}.
	 */
	boolean holds(String id, Instant now) {
		return server.equals(id) && now.isBefore(reconnectAt)
				&& (phase == Maintenance.Phase.UPDATE || !now.isBefore(at));
	}

	/** One line per field, as the client stores it next to its settings. */
	String stored() {
		return String.join("\n", server, phase.name(), at.toString(), client == null ? "" : client,
				reconnectAt.toString()) + "\n";
	}

	/** A stored notice; empty when it cannot be read. */
	static Optional<MaintenanceNotice> parse(String stored) {
		String[] lines = stored.split("\n", -1);
		if (lines.length < 5) {
			return Optional.empty();
		}
		try {
			return Optional.of(new MaintenanceNotice(lines[0].strip(), Maintenance.Phase.valueOf(lines[1].strip()),
					Instant.parse(lines[2].strip()), lines[3].isBlank() ? null : lines[3].strip(),
					Instant.parse(lines[4].strip())));
		}
		catch (IllegalArgumentException | DateTimeException ex) {
			return Optional.empty();
		}
	}

	/** The web UI's view: the notice, or {@code null} when no update is known. */
	public record View(MaintenanceNotice notice) {
	}
}
