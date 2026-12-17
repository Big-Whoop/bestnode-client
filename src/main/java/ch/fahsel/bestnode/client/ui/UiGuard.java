package ch.fahsel.bestnode.client.ui;

import ch.fahsel.bestnode.client.i18n.Messages;
import ch.fahsel.bestnode.client.i18n.Text;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Set;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.HandlerFilterFunction;
import org.springframework.web.reactive.function.server.HandlerFunction;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

/**
 * Checks every request to the web UI before it is handled (spec F10, "Protecting the UI"): an allowed
 * {@code Host}; for a request that changes something an {@code Origin} of the UI itself and a JSON body; then the
 * session cookie, which only {@code GET /?key=<this start's key>} hands out, when the UI is bound beyond loopback;
 * on loopback no key is needed (Peter, 2026-12-12). The cookie outlives restarts: a browser let in once stays
 * remembered until it has not opened the UI for {@link UiAccess#REMEMBERED} or the browsers are forgotten (Peter,
 * 2026-12-16).
 */
final class UiGuard implements HandlerFilterFunction<ServerResponse, ServerResponse> {

	private static final Set<HttpMethod> READING = Set.of(HttpMethod.GET, HttpMethod.HEAD);

	private static final String HOW_TO_OPEN = """
			<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="color-scheme" content="light dark">
			<title>BestNode client</title></head><body style="font-family: system-ui, sans-serif; margin: 2rem">
			<h1>BestNode client</h1>
			<p>This browser has not been let in, or was forgotten. Open the address with the key that the client wrote to
			its log at startup, or start the client again on this machine: it opens the UI in the default browser.</p>
			</body></html>
			""";

	private final UiAccess access;

	UiGuard(UiAccess access) {
		this.access = access;
	}

	@Override
	public Mono<ServerResponse> filter(ServerRequest request, HandlerFunction<ServerResponse> next) {
		String host = request.headers().firstHeader(HttpHeaders.HOST);
		if (!access.allowedHost(host)) {
			return problem(HttpStatus.FORBIDDEN, Text.of("client.host", "host", host), request);
		}
		boolean reading = READING.contains(request.method());
		if (!reading) {
			if (!UiAccess.sameOrigin(request.headers().firstHeader(HttpHeaders.ORIGIN), host)) {
				return problem(HttpStatus.FORBIDDEN, Text.of("client.origin"), request);
			}
			boolean hasBody = request.method() == HttpMethod.POST || request.method() == HttpMethod.PUT;
			if (hasBody && !request.headers().contentType().map(MediaType.APPLICATION_JSON::isCompatibleWith).orElse(false)) {
				return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, Text.of("client.json"), request);
			}
		}
		String address = request.remoteAddress().map(InetSocketAddress::getAddress).map(UiAccess::urlHost).orElse("?");
		if (!access.keyNeeded()) {
			// an address with a key from an earlier start still works
			return reading && request.path().equals("/") && request.queryParam("key").isPresent()
					? ServerResponse.seeOther(URI.create("/")).build() : next.handle(request);
		}
		boolean entering = reading && request.path().equals("/") && request.queryParam("key").isPresent();
		HttpCookie cookie = request.cookies().getFirst(access.cookie());
		if (cookie != null && access.validSession(cookie.getValue())) {
			if (entering) {
				// a remembered browser with an address of an earlier start, e.g. a bookmark, needs no key
				return ServerResponse.seeOther(URI.create("/")).cookie(access.sessionCookie(cookie.getValue())).build();
			}
			if (reading && request.path().equals("/")) {
				// a browser that opens the UI stays remembered for as long again
				request.exchange().getResponse().addCookie(access.sessionCookie(cookie.getValue()));
			}
			return next.handle(request);
		}
		if (entering) {
			return enter(request.queryParam("key").get(), address, request);
		}
		if (request.path().startsWith("/api/")) {
			return problem(HttpStatus.UNAUTHORIZED, Text.of("client.key"), request);
		}
		return ServerResponse.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.TEXT_HTML).bodyValue(HOW_TO_OPEN);
	}

	private Mono<ServerResponse> enter(String key, String address, ServerRequest request) {
		if (access.refused(address)) {
			return problem(HttpStatus.TOO_MANY_REQUESTS, Text.of("client.tooMany"), request);
		}
		if (!access.checkKey(key, address)) {
			return ServerResponse.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.TEXT_HTML).bodyValue(HOW_TO_OPEN);
		}
		return ServerResponse.seeOther(URI.create("/")).cookie(access.sessionCookie()).build();
	}

	/** An error of the API, said in the language of the request (F48). */
	static Mono<ServerResponse> problem(HttpStatus status, Text text, ServerRequest request) {
		return ServerResponse.status(status).contentType(MediaType.APPLICATION_JSON)
			.bodyValue(new Problem(text.in(Messages.BUNDLED.of(request.headers().asHttpHeaders()))));
	}

	/** The body of every error the API answers. */
	record Problem(String error) {
	}
}
