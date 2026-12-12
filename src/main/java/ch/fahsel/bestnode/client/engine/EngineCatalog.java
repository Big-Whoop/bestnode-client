package ch.fahsel.bestnode.client.engine;

/**
 * The engines the client may start, as they are configured now. The web UI changes them while the client runs
 * (F10), so they are asked for each time an engine is started, never kept.
 */
@FunctionalInterface
public interface EngineCatalog {

	/** The engines and the limits of their conversation, as configured at this moment. */
	EngineProperties engines();
}
