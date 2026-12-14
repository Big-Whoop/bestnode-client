package ch.fahsel.bestnode.client.update;

/** An update that cannot be checked, downloaded or installed (F25); its message says why, for the web UI. */
public class UpdateException extends RuntimeException {

	public UpdateException(String message) {
		super(message);
	}

	public UpdateException(String message, Throwable cause) {
		super(message, cause);
	}
}
