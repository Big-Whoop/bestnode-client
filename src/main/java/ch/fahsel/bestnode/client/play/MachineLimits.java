package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Limits;
import java.util.Optional;

/** The client's hard limits and its engines' footprints as they are now (F22); the guard asks at every assign. */
public interface MachineLimits {

	Limits limits();

	/** What one game of the engine costs its client, if it was measured for its current configuration. */
	Optional<Footprint> footprint(String engine);
}
