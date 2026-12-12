package ch.fahsel.bestnode.client.link;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.server.*}: the server this client plays for. Without a URL the client connects nowhere.
 *
 * @param url the server's WebSocket endpoint, {@code ws://} or {@code wss://}, ending in {@code /ws/client}
 * @param name the client's name; enough on an open server, ignored when a token is given
 * @param token the client's token from the server's configuration; at least 32 characters
 * @param engine the configured engine this client plays with; may be left out when only one is configured
 * @param connectTimeout how long connecting may take
 */
@ConfigurationProperties("bestnode.server")
public record ServerProperties(URI url, String name, String token, String engine,
		@DefaultValue("10s") Duration connectTimeout) {

	/** The shortest token a server accepts. */
	static final int MIN_TOKEN_LENGTH = 32;

	public ServerProperties {
		if (token != null && token.isBlank()) {
			token = null;
		}
		if (name != null && name.isBlank()) {
			name = null;
		}
		if (engine != null && engine.isBlank()) {
			engine = null;
		}
		if (url != null) {
			if (!"ws".equals(url.getScheme()) && !"wss".equals(url.getScheme())) {
				throw new IllegalArgumentException("bestnode.server.url must start with ws:// or wss://: " + url);
			}
			if (name == null && token == null) {
				throw new IllegalArgumentException("bestnode.server.name or bestnode.server.token must be set");
			}
		}
		if (token != null && token.length() < MIN_TOKEN_LENGTH) {
			throw new IllegalArgumentException(
					"bestnode.server.token must have at least " + MIN_TOKEN_LENGTH + " characters");
		}
		if (name != null && (name.length() > 100 || name.chars().anyMatch(Character::isISOControl))) {
			throw new IllegalArgumentException("bestnode.server.name must be at most 100 printable characters");
		}
		if (connectTimeout.isNegative() || connectTimeout.isZero()) {
			throw new IllegalArgumentException("bestnode.server.connect-timeout must be positive: " + connectTimeout);
		}
	}

	@Override
	public String toString() {
		return "ServerProperties[url=" + url + ", name=" + name + ", token=" + (token == null ? null : "***")
				+ ", engine=" + engine + ", connectTimeout=" + connectTimeout + "]";
	}
}
