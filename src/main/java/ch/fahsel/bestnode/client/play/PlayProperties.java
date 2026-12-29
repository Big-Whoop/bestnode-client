package ch.fahsel.bestnode.client.play;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How assigned games are played.
 *
 * @param infoInterval at most one {@code info} per seat is sent to the server in this time (ADR 0006)
 * @param reassignTimeout how long after a sign-in a seat waits for the server to assign it again before it ends
 *        (F12)
 * @param heldReassignTimeout the same for a seat held by a pause (F24, F53)
 */
@ConfigurationProperties("bestnode")
public record PlayProperties(@DefaultValue("100ms") Duration infoInterval,
		@DefaultValue("30s") Duration reassignTimeout, @DefaultValue("5m") Duration heldReassignTimeout) {

	/** With the default reassign timeout of 30 s. */
	public PlayProperties(Duration infoInterval) {
		this(infoInterval, Duration.ofSeconds(30));
	}

	/** With the default timeout of 5 min for held seats. */
	public PlayProperties(Duration infoInterval, Duration reassignTimeout) {
		this(infoInterval, reassignTimeout, Duration.ofMinutes(5));
	}

	@ConstructorBinding
	public PlayProperties {
		if (infoInterval.isNegative() || infoInterval.isZero()) {
			throw new IllegalArgumentException("bestnode.info-interval must be positive: " + infoInterval);
		}
		if (reassignTimeout.isNegative() || reassignTimeout.isZero()) {
			throw new IllegalArgumentException("bestnode.reassign-timeout must be positive: " + reassignTimeout);
		}
		if (heldReassignTimeout.isNegative() || heldReassignTimeout.isZero()) {
			throw new IllegalArgumentException("bestnode.held-reassign-timeout must be positive: " + heldReassignTimeout);
		}
	}
}
