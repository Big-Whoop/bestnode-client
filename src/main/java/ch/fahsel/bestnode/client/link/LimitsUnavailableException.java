package ch.fahsel.bestnode.client.link;

/**
 * The limits cannot be changed while connected (F44): the client is not connected, the server speaks a protocol
 * before 0.17, or it did not answer in time.
 */
public class LimitsUnavailableException extends IllegalStateException {

	public LimitsUnavailableException(String message) {
		super(message);
	}
}
