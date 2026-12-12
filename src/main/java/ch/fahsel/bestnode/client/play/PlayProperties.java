package ch.fahsel.bestnode.client.play;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How assigned games are played.
 *
 * @param infoInterval at most one {@code info} per seat is sent to the server in this time (ADR 0006)
 */
@ConfigurationProperties("bestnode")
public record PlayProperties(@DefaultValue("100ms") Duration infoInterval) {

	public PlayProperties {
		if (infoInterval.isNegative() || infoInterval.isZero()) {
			throw new IllegalArgumentException("bestnode.info-interval must be positive: " + infoInterval);
		}
	}
}
