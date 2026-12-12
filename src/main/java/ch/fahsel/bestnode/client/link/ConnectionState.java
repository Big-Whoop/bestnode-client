package ch.fahsel.bestnode.client.link;

import java.time.Instant;

/**
 * Where the connection to a server stands, as the web UI shows it.
 *
 * @param server the id of the server, {@code null} when offline and never connected
 * @param phase the phase
 * @param since when the phase began
 * @param software what the server reported in its {@code hello}, once connected
 * @param protocol the server's protocol version, once connected
 * @param code the close code when the server refused or closed the connection
 * @param reason why the connection is refused, lost or offline, if known
 */
public record ConnectionState(String server, Phase phase, Instant since, String software, String protocol,
		Integer code, String reason) {

	public static ConnectionState offline(String server, Instant since, String reason) {
		return new ConnectionState(server, Phase.OFFLINE, since, null, null, null, reason);
	}

	/** Whether the client is on its way to, on, or on its way off a server. */
	public boolean active() {
		return phase == Phase.CONNECTING || phase == Phase.CONNECTED || phase == Phase.DISCONNECTING;
	}

	public enum Phase {
		/** Not connected; connecting is up to the user. */
		OFFLINE,
		/** Connecting, or waiting for the server's {@code hello}. */
		CONNECTING,
		/** Signed in; games may be assigned. */
		CONNECTED,
		/** Plays its running games to their end and refuses new ones, then disconnects. */
		DISCONNECTING,
		/** The server closed the connection with a code that says it does not take this client. */
		REFUSED,
		/** The connection failed or ended without the user asking. */
		LOST
	}
}
