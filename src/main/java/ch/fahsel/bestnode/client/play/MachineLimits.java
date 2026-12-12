package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Limits;

/**
 * The client's limits {@code loaded} and {@code busy} as they are now; the web UI changes them while the client runs
 * (F10), and the guard applies a change at once.
 */
@FunctionalInterface
public interface MachineLimits {

	Limits limits();
}
