package ch.fahsel.bestnode.client.engine;

/** The engine's process ended while an answer was waited for. */
public class EngineExitedException extends EngineException {

	private static final long serialVersionUID = 1L;

	public EngineExitedException(String engine) {
		super(engine + " exited");
	}
}
