package ch.fahsel.bestnode.client.engine;

/** An engine that cannot be used: it did not start, did not answer in time or rejected its configuration. */
public class EngineException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public EngineException(String message) {
		super(message);
	}

	public EngineException(String message, Throwable cause) {
		super(message, cause);
	}
}
