package ch.fahsel.bestnode.client.settings;

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.servers}: the servers the user keeps (F10). The client connects to one of them at a time, and
 * only when the user says so.
 *
 * @param servers the servers, by unique id
 */
@ConfigurationProperties("bestnode")
public record ServersProperties(@DefaultValue List<Server> servers) {

	/** The shortest token a server accepts. */
	public static final int MIN_TOKEN_LENGTH = 32;

	/** The path of a server's client endpoint. */
	static final String ENDPOINT = "/ws/client";

	public ServersProperties {
		servers = List.copyOf(servers);
		Set<String> ids = new HashSet<>();
		for (int i = 0; i < servers.size(); i++) {
			Server server = servers.get(i);
			String property = "bestnode.servers[" + i + "]";
			server.check(property);
			if (!ids.add(server.id())) {
				throw new IllegalArgumentException(property + ".id: " + server.id() + " is configured twice");
			}
		}
	}

	/**
	 * One server.
	 *
	 * @param id unique, chosen by the user
	 * @param url the server's WebSocket endpoint, {@code ws://} or {@code wss://}, ending in {@code /ws/client}; a URL
	 *        without a path gets {@code /ws/client}, the server's endpoint, because the site alone answers 200 to the
	 *        upgrade and the connection fails with "Invalid handshake response"
	 * @param name the client's name on this server; enough on an open server
	 * @param token the client's token from the server's configuration, at least 32 characters
	 * @param connectTimeout how long connecting may take
	 */
	public record Server(String id, URI url, String name, String token, @DefaultValue("10s") Duration connectTimeout) {

		public Server {
			id = blankToNull(id);
			url = withEndpoint(url);
			name = blankToNull(name);
			token = blankToNull(token);
		}

		void check(String property) {
			if (id == null) {
				throw new IllegalArgumentException(property + ".id must not be blank");
			}
			if (id.length() > 100 || id.chars().anyMatch(Character::isISOControl) || id.contains("/")) {
				throw new IllegalArgumentException(property + ".id must be at most 100 printable characters without /");
			}
			if (url == null) {
				throw new IllegalArgumentException(property + ".url must be set");
			}
			if (!"ws".equals(url.getScheme()) && !"wss".equals(url.getScheme()) || url.getHost() == null) {
				throw new IllegalArgumentException(property + ".url must start with ws:// or wss:// and name a host: " + url);
			}
			if (name == null && token == null) {
				throw new IllegalArgumentException(property + ".name or " + property + ".token must be set");
			}
			if (token != null && token.length() < MIN_TOKEN_LENGTH) {
				throw new IllegalArgumentException(
						property + ".token must have at least " + MIN_TOKEN_LENGTH + " characters");
			}
			if (name != null && (name.length() > 100 || name.chars().anyMatch(Character::isISOControl) || name.contains("/"))) {
				throw new IllegalArgumentException(property + ".name must be at most 100 printable characters without /");
			}
			if (connectTimeout == null || !connectTimeout.isPositive()) {
				throw new IllegalArgumentException(property + ".connect-timeout must be positive: " + connectTimeout);
			}
		}

		@Override
		public String toString() {
			return "Server[id=" + id + ", url=" + url + ", name=" + name + ", token=" + (token == null ? null : "***")
					+ ", connectTimeout=" + connectTimeout + "]";
		}

		/** The URL with the server's client endpoint when it names only the site. */
		static URI withEndpoint(URI url) {
			if (url == null || url.isOpaque() || url.getRawAuthority() == null || url.getRawPath() != null && !url.getRawPath().isEmpty()
					&& !"/".equals(url.getRawPath())) {
				return url;
			}
			return URI.create(url.getScheme() + "://" + url.getRawAuthority() + ENDPOINT);
		}

		private static String blankToNull(String value) {
			return value == null || value.isBlank() ? null : value.strip();
		}
	}
}
