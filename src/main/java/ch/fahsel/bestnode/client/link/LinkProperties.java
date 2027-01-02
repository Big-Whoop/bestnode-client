package ch.fahsel.bestnode.client.link;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.link.*}: the connection to a server.
 *
 * @param silenceTimeout how long the server may send nothing before the connection counts as lost; the server pings
 *        every 5 s, so silence means that the network lost the connection without telling either side
 */
@ConfigurationProperties("bestnode.link")
public record LinkProperties(@DefaultValue("20s") Duration silenceTimeout) {

	public LinkProperties {
		if (!silenceTimeout.isPositive()) {
			throw new IllegalArgumentException("bestnode.link.silence-timeout must be positive: " + silenceTimeout);
		}
	}
}
