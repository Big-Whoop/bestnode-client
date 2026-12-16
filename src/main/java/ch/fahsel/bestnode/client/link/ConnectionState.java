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
 * @param reason why the connection is refused, lost or offline, if known; while reconnecting the last error
 * @param attempt while reconnecting, the number of the attempt that runs or comes next, from 1 (F06)
 * @param nextAttempt while reconnecting, when the next attempt starts; {@code null} while one runs
 * @param account once connected, the name the client plays under on the server, {@code username/client} (F05)
 * @param authorization while authorizing, the code the user approves in the browser (F05)
 */
public record ConnectionState(String server, Phase phase, Instant since, String software, String protocol,
		Integer code, String reason, Integer attempt, Instant nextAttempt, String account, Authorization authorization) {

	/** A state outside reconnecting and authorizing. */
	public ConnectionState(String server, Phase phase, Instant since, String software, String protocol, Integer code,
			String reason) {
		this(server, phase, since, software, protocol, code, reason, null, null, null, null);
	}

	/** A state while reconnecting. */
	public ConnectionState(String server, Phase phase, Instant since, String software, String protocol, Integer code,
			String reason, Integer attempt, Instant nextAttempt) {
		this(server, phase, since, software, protocol, code, reason, attempt, nextAttempt, null, null);
	}

	/** Waiting for the user to approve the client in the browser. */
	public static ConnectionState authorizing(String server, Instant since, Authorization authorization) {
		return new ConnectionState(server, Phase.AUTHORIZING, since, null, null, null, null, null, null, null,
				authorization);
	}

	/** This state with the account the client plays under. */
	public ConnectionState withAccount(String name) {
		return new ConnectionState(server, phase, since, software, protocol, code, reason, attempt, nextAttempt, name,
				authorization);
	}

	/**
	 * A device authorization the user approves on the server's site (RFC 8628, F05).
	 *
	 * @param userCode the code to compare, {@code ABCD-EFGH}
	 * @param verificationUri the server's page where the code is entered
	 * @param verificationUriComplete the same page with the code in it
	 * @param expiresAt when the code expires
	 */
	public record Authorization(String userCode, String verificationUri, String verificationUriComplete,
			Instant expiresAt) {
	}

	/** The reason of the state a disconnect by the user leaves. */
	static final String DISCONNECTED = "disconnected";

	/** The reason of the state a disconnect by the user leaves while the client waited for the approval. */
	static final String CANCELLED = "the authorization was cancelled";

	public static ConnectionState offline(String server, Instant since, String reason) {
		return new ConnectionState(server, Phase.OFFLINE, since, null, null, null, reason);
	}

	/** Whether the user disconnected, also while the client waited for the approval, rather than a failure. */
	public boolean disconnectedByUser() {
		return phase == Phase.OFFLINE && (DISCONNECTED.equals(reason) || CANCELLED.equals(reason));
	}

	/** Whether the client is on its way to, on, or on its way off a server. */
	public boolean active() {
		return phase == Phase.AUTHORIZING || phase == Phase.CONNECTING || phase == Phase.CONNECTED || phase == Phase.DISCONNECTING
				|| phase == Phase.RECONNECTING;
	}

	public enum Phase {
		/** Not connected; connecting is up to the user. */
		OFFLINE,
		/**
		 * The client asked the server for a token and waits until the user approves it in the browser (device
		 * authorization, F05); a cancel ends it.
		 */
		AUTHORIZING,
		/** Connecting, or waiting for the server's {@code hello}. */
		CONNECTING,
		/** Signed in; games may be assigned. */
		CONNECTED,
		/** Plays its running games to their end and refuses new ones, then disconnects. */
		DISCONNECTING,
		/** The server closed the connection with a code that says it does not take this client. */
		REFUSED,
		/** The connection failed or ended without the user asking, and the client does not reconnect. */
		LOST,
		/**
		 * A signed-in connection was lost; the client connects again by itself until it is signed in or the user
		 * disconnects (F06).
		 */
		RECONNECTING
	}
}
