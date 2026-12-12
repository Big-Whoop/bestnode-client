package ch.fahsel.bestnode.client.settings;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.limits} (F09): how much of the machine the client's engines may use at once.
 *
 * @param announced how many engines are announced, the first ones in configuration order; {@code null} for all
 * @param loaded how many engine processes may run at the same time
 * @param busy how many engines may search or ponder at the same time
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
}
