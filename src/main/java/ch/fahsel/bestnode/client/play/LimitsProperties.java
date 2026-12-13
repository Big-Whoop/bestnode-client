package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Limits;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code bestnode.limits}: how much of its machine the client lets its engines use at once (ADR 0019 of
 * bestnode-server). A setting of the machine, not of a server. Empty values are automatic (F20, ADR 0032): {@code busy}
 * half the physical cores, at least 1 and at most 4; {@code loaded} one more than {@code busy}.
 *
 * @param announced how many engines are announced to the server, the first of {@code bestnode.engines}; {@code null}
 *        for all
 * @param loaded how many engine processes may run at once; {@code null} for automatic
 * @param busy how many engines may search or ponder at once, at most {@code loaded}; {@code null} for automatic
 */
@ConfigurationProperties("bestnode.limits")
public record LimitsProperties(Integer announced, Integer loaded, Integer busy) {

	public LimitsProperties {
		if (announced != null && announced < 1) {
			throw new IllegalArgumentException("bestnode.limits.announced must be at least 1 or empty: " + announced);
		}
		if (loaded != null && loaded < 1) {
			throw new IllegalArgumentException("bestnode.limits.loaded must be at least 1 or empty: " + loaded);
		}
		if (busy != null && (busy < 1 || loaded != null && busy > loaded)) {
			throw new IllegalArgumentException("bestnode.limits.busy must be at least 1 and at most bestnode.limits.loaded ("
					+ loaded + ") or empty: " + busy);
		}
	}

	/** Both automatic, all engines announced. */
	public static LimitsProperties automatic() {
		return new LimitsProperties(null, null, null);
	}

	/** {@code busy} on a machine with these physical cores: as set, else automatic, never above a set {@code loaded}. */
	public int busy(int cores) {
		if (busy != null) {
			return busy;
		}
		int automatic = Limits.automatic(cores);
		return loaded == null ? automatic : Math.min(automatic, loaded);
	}

	/** {@code loaded} on a machine with these physical cores: as set, else {@code busy} + 1. */
	public int loaded(int cores) {
		return loaded != null ? loaded : busy(cores) + 1;
	}

	/** The limits as the server learns them, with the machine's cores. */
	public Limits limits(int cores) {
		return new Limits(loaded(cores), busy(cores), cores);
	}
}
