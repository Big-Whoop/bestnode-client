package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import io.netty.channel.ChannelOption;
import io.netty.handler.codec.http.HttpHeaderNames;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/**
 * Where a server's site lives now: a site that answers its address with a permanent redirect (301 or 308), such as
 * {@code www.bestnode.org} to {@code play.bestnode.org}, has moved, and the client connects to the new address. A
 * WebSocket handshake follows no redirect, so the client asks the WebSocket's address over http(s) once before it
 * connects; a server there answers anything but a permanent redirect.
 *
 * <p>The client sends its token to the server it connects to, so it follows a redirect only within the same site:
 * to the same host, to the host without a leading {@code www.}, or to a host below that (an IP address or a name
 * without a dot only to itself); never from {@code wss} to {@code ws}. Anything else, and a site that cannot be reached, leaves the address as it is.
 */
@Component
public class ServerAddress {

	private static final Logger LOG = LoggerFactory.getLogger(ServerAddress.class);

	private static final String WWW = "www.";

	private static final Pattern IP_V4 = Pattern.compile("[0-9.]+");

	private final LocalMachine machine;

	public ServerAddress(LocalMachine machine) {
		this.machine = machine;
	}

	/** The server's new WebSocket URL when its site moved for good; empty when it did not, or cannot be asked. */
	public Mono<URI> moved(ServersProperties.Server server) {
		// the WebSocket's own address over http(s): a redirect of the site's pages alone (say from the apex to www)
		// does not move the server, a site that moved as a whole does
		URI asked = DeviceAuthorization.originOf(server.url()).resolve(server.url().getRawPath());
		return HttpClient.create()
			.resolver(machine.hostNames())
			.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) server.connectTimeout().toMillis())
			.responseTimeout(server.connectTimeout())
			.head()
			.uri(asked.toString())
			.response()
			.flatMap(response -> Mono.justOrEmpty(movedTo(server.url(), response.status().code(),
					response.responseHeaders().get(HttpHeaderNames.LOCATION))))
			.onErrorResume(error -> {
				LOG.debug("Asking {} whether it moved failed: {}", asked, error.toString());
				return Mono.empty();
			});
	}

	/**
	 * The WebSocket URL a site's answer moves the server to: the redirect's scheme, host and port with the URL's
	 * path; empty unless the answer is a permanent redirect within the same site that changes the URL.
	 *
	 * @param url the server's WebSocket URL
	 * @param status the status of the site's answer
	 * @param location the answer's {@code Location}, absolute or relative to the site
	 */
	static Optional<URI> movedTo(URI url, int status, String location) {
		if ((status != 301 && status != 308) || location == null || location.isBlank()) {
			return Optional.empty();
		}
		URI target;
		try {
			target = DeviceAuthorization.originOf(url).resolve(new URI(location.strip()));
		}
		catch (URISyntaxException | IllegalArgumentException ex) {
			return Optional.empty();
		}
		String scheme = "https".equalsIgnoreCase(target.getScheme()) ? "wss"
				: "http".equalsIgnoreCase(target.getScheme()) ? "ws" : null;
		if (scheme == null || target.getHost() == null || ("wss".equals(url.getScheme()) && !"wss".equals(scheme))
				|| !sameSite(url.getHost(), target.getHost())) {
			return Optional.empty();
		}
		try {
			URI moved = new URI(scheme, null, target.getHost(), target.getPort(), url.getPath(), url.getQuery(), null);
			return moved.equals(url) ? Optional.empty() : Optional.of(moved);
		}
		catch (URISyntaxException ex) {
			return Optional.empty();
		}
	}

	/** Whether a redirect from this host to that one stays within the site (see the class). */
	static boolean sameSite(String from, String to) {
		if (from == null || to == null) {
			return false;
		}
		String host = from.toLowerCase(Locale.ROOT);
		String target = to.toLowerCase(Locale.ROOT);
		if (target.equals(host)) {
			return true;
		}
		if (!host.contains(".") || host.contains(":") || IP_V4.matcher(host).matches()) {
			return false;
		}
		String site = host.startsWith(WWW) ? host.substring(WWW.length()) : host;
		return target.equals(site) || target.endsWith("." + site);
	}
}
