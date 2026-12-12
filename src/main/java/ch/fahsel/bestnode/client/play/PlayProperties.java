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
 */
@ConfigurationProperties("bestnode")
public record PlayProperties(@DefaultValue("100ms") Duration infoInterval,
		@DefaultValue("30s") Duration reassignTimeout) {

	/** With the default reassign timeout of 30 s. */
	public PlayProperties(Duration infoInterval) {
		this(infoInterval, Duration.ofSeconds(30));
	}

	@ConstructorBinding
	public PlayProperties {
		if (infoInterval.isNegative() || infoInterval.isZero()) {
			throw new IllegalArgumentException("bestnode.info-interval must be positive: " + infoInterval);
		}
		if (reassignTimeout.isNegative() || reassignTimeout.isZero()) {
			throw new IllegalArgumentException("bestnode.reassign-timeout must be positive: " + reassignTimeout);
		}
	}
}
