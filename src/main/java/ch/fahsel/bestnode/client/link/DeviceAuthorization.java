package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import io.netty.channel.ChannelOption;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/**
 * Asks a server for a client token the way TVs and command-line tools sign in (device authorization grant, RFC
 * 8628; server ADR 0023): the server answers a code, the user approves it on the server's site in the browser,
 * and meanwhile the client asks for the token every few seconds. The client never sees a password. These are HTTP
 * calls of the server's site, so they live in {@code link} with the WebSocket.
 */
@Component
public class DeviceAuthorization {

	private static final Logger LOG = LoggerFactory.getLogger(DeviceAuthorization.class);

	/** What RFC 8628 adds to the interval for each {@code slow_down}. */
	static final Duration SLOW_DOWN = Duration.ofSeconds(5);

	private final LocalMachine machine;

	public DeviceAuthorization(LocalMachine machine) {
		this.machine = machine;
	}

	/** A client whose calls fail when the server does not connect or answer within the server's connect timeout. */
	private WebClient http(ServersProperties.Server server) {
		var netty = HttpClient.create()
			.resolver(machine.hostNames())
			.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) server.connectTimeout().toMillis())
			.responseTimeout(server.connectTimeout());
		return WebClient.builder().clientConnector(new ReactorClientHttpConnector(netty)).build();
	}

	/**
	 * The token for this client: asks for a code, shows it, and polls until the user approves it. Empty when the
	 * server has no accounts (yolo mode or a server before F05), which takes the client by its name. Fails with
	 * {@link AuthorizationEndedException} when the user denies the code or it expires.
	 *
	 * @param name the client's own name, the proposal for its name on the server
	 * @param shown gets the code to show while the client waits
	 */
	public Mono<Token> authorize(ServersProperties.Server server, String name, Consumer<ConnectionState.Authorization> shown) {
		URI origin = originOf(server.url());
		WebClient http = http(server);
		return http.post()
			.uri(origin.resolve("/api/client-authorizations"))
			.contentType(MediaType.APPLICATION_JSON)
			.bodyValue(new Request(name, ServerLink.SOFTWARE))
			.retrieve()
			.bodyToMono(Grant.class)
			.onErrorResume(WebClientResponseException.class, error -> error.getStatusCode() == HttpStatus.NOT_FOUND
					? Mono.empty() : Mono.error(refused(error)))
			.flatMap(grant -> {
				if (!webPage(grant.verificationUri()) || !webPage(grant.verificationUriComplete())) {
					// the client's UI opens it: never anything but a web page, whatever the server sends
					return Mono.error(new AuthorizationEndedException("the server sent no web page to approve the client"));
				}
				Instant expiresAt = Instant.now().plusSeconds(grant.expiresIn());
				LOG.info("Approve this client on {} with the code {}: {}", origin, grant.userCode(),
						grant.verificationUriComplete());
				shown.accept(new ConnectionState.Authorization(grant.userCode(), grant.verificationUri(),
						grant.verificationUriComplete(), expiresAt));
				return poll(http, origin, grant.deviceCode(), Duration.ofSeconds(Math.max(1, grant.interval())), expiresAt);
			});
	}

	/** Asks for the token after the interval, again until there is an answer other than "pending". */
	private Mono<Token> poll(WebClient http, URI origin, String deviceCode, Duration interval, Instant expiresAt) {
		return Mono.delay(interval).then(Mono.defer(() -> {
			if (Instant.now().isAfter(expiresAt)) {
				return Mono.error(new AuthorizationEndedException("the code expired before it was approved"));
			}
			return http.post()
				.uri(origin.resolve("/api/client-authorizations/token"))
				.contentType(MediaType.APPLICATION_JSON)
				.bodyValue(new DeviceCode(deviceCode))
				.retrieve()
				.bodyToMono(Token.class)
				.onErrorResume(WebClientResponseException.class, error -> {
					String code = errorOf(error);
					return switch (code) {
						case "authorization_pending" -> poll(http, origin, deviceCode, interval, expiresAt);
						case "slow_down" -> poll(http, origin, deviceCode, interval.plus(SLOW_DOWN), expiresAt);
						case "access_denied" -> Mono.error(new AuthorizationEndedException("the client was denied"));
						case "expired_token" -> Mono.error(new AuthorizationEndedException("the code expired"));
						default -> Mono.error(refused(error));
					};
				});
		}));
	}

	/** Whether a URL from the server is a web page: {@code http} or {@code https} with a host. */
	static boolean webPage(String url) {
		try {
			URI uri = url == null ? null : new URI(url);
			return uri != null && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) && uri.getHost() != null;
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

	/** The site of a server's WebSocket URL: {@code wss} becomes {@code https}, {@code ws} {@code http}. */
	static URI originOf(URI url) {
		String scheme = "wss".equals(url.getScheme()) ? "https" : "http";
		return URI.create(scheme + "://" + url.getRawAuthority() + "/");
	}

	private static String errorOf(WebClientResponseException error) {
		if (error.getStatusCode() != HttpStatus.BAD_REQUEST) {
			return "";
		}
		try {
			ErrorBody body = error.getResponseBodyAs(ErrorBody.class);
			return body == null || body.error() == null ? "" : body.error();
		}
		catch (IllegalStateException | IllegalArgumentException ex) {
			return "";
		}
	}

	private static AuthorizationEndedException refused(WebClientResponseException error) {
		String reason = null;
		try {
			ErrorBody body = error.getResponseBodyAs(ErrorBody.class);
			reason = body == null ? null : body.reason() != null ? body.reason() : body.error();
		}
		catch (IllegalStateException | IllegalArgumentException ex) {
			// no readable body: the status says enough
		}
		return new AuthorizationEndedException("the server answered " + error.getStatusCode().value()
				+ (reason == null ? "" : ": " + reason));
	}

	/**
	 * The token, once approved.
	 *
	 * @param token the client's token
	 * @param name the name the client plays under, {@code username/client}
	 */
	public record Token(String token, String name) {
	}

	record Request(String name, String software) {
	}

	record Grant(String deviceCode, String userCode, String verificationUri, String verificationUriComplete,
			long expiresIn, long interval) {
	}

	record DeviceCode(String deviceCode) {
	}

	record ErrorBody(String error, String reason) {
	}

	/** The authorization ended without a token: denied, expired, or refused by the server. */
	public static final class AuthorizationEndedException extends IllegalStateException {

		AuthorizationEndedException(String message) {
			super(message);
		}
	}
}
