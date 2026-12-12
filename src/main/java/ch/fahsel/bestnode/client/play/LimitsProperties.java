package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Limits;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.limits}: how much of its machine the client lets its engines use at once (ADR 0019 of
 * bestnode-server). A setting of the machine, not of a server.
 *
 * @param announced how many engines are announced to the server, the first of {@code bestnode.engines}; {@code null}
 *        for all
 * @param loaded how many engine processes may run at once
 * @param busy how many engines may search or ponder at once, at most {@code loaded}
 */
@ConfigurationProperties("bestnode.limits")
public record LimitsProperties(Integer announced, @DefaultValue("2") int loaded, @DefaultValue("1") int busy) {

	public LimitsProperties {
		if (announced != null && announced < 1) {
			throw new IllegalArgumentException("bestnode.limits.announced must be at least 1 or empty: " + announced);
		}
		if (loaded < 1) {
			throw new IllegalArgumentException("bestnode.limits.loaded must be at least 1: " + loaded);
		}
		if (busy < 1 || busy > loaded) {
			throw new IllegalArgumentException(
					"bestnode.limits.busy must be at least 1 and at most bestnode.limits.loaded (" + loaded + "): " + busy);
		}
	}

	/** The limits as the server learns them. */
	public Limits limits() {
		return new Limits(loaded, busy);
	}
}
