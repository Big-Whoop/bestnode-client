package ch.fahsel.bestnode.client.ui;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.ResponseCookie;

/**
 * Who may use the web UI: a browser that opened it once with a start's key and holds the session cookie it got for
 * it, through a host name the UI answers to. The session is kept next to the settings file, so that the client
 * remembers the browsers it let in across restarts until they are forgotten (Peter, 2026-12-16). Wrong keys are
 * counted per address; after {@value #WRONG_KEYS_ALLOWED} within a minute the address is refused for a minute.
 */
final class UiAccess {

	/** More addresses than this with wrong keys, and those without one in the last minute are forgotten. */
	private static final int ADDRESSES_KEPT = 10_000;

	static final int WRONG_KEYS_ALLOWED = 10;

	private static final Duration WINDOW = Duration.ofMinutes(1);

	private static final SecureRandom RANDOM = new SecureRandom();

	private final String key = random();

	/** How long a browser stays remembered after it last opened the UI; the longest that browsers keep a cookie. */
	static final Duration REMEMBERED = Duration.ofDays(400);

	/** The session the remembered browsers hold, null until it is read or made at the start. */
	private volatile String session;

	private final Clock clock;

	private volatile Set<String> hosts = Set.of();

	private volatile String cookie = cookie(0);

	private final Map<String, Deque<Instant>> wrongKeys = new ConcurrentHashMap<>();

	private final boolean keyNeeded;

	/**
	 * @param keyNeeded whether a browser needs this start's key: only when the UI is bound beyond loopback; on
	 * loopback the {@code Host} and {@code Origin} checks alone keep web pages out (Peter, 2026-12-12)
	 */
	UiAccess(Clock clock, boolean keyNeeded) {
		this.clock = clock;
		this.keyNeeded = keyNeeded;
	}

	boolean keyNeeded() {
		return keyNeeded;
	}

	String key() {
		return key;
	}

	/** Takes the session the remembered browsers hold: the saved one at the start, a new one when they are forgotten. */
	void remember(String session) {
		if (!wellFormed(session)) {
			throw new IllegalArgumentException("not a session made by the client");
		}
		this.session = session;
	}

	/** A new session; every browser that holds an older one is forgotten once it is remembered instead. */
	static String newSession() {
		return random();
	}

	/** Whether a saved session is one that {@link #newSession()} makes: 32 bytes, URL-safe Base64 without padding. */
	static boolean wellFormed(String session) {
		return session != null && session.matches("[A-Za-z0-9_-]{43}");
	}

	/** The cookie that lets a browser in with the current session, kept by the browser for {@link #REMEMBERED}. */
	ResponseCookie sessionCookie() {
		return sessionCookie(session);
	}

	/**
	 * The cookie with a session the browser presented: renewing it never hands a browser forgotten meanwhile the
	 * session that replaced its own.
	 */
	ResponseCookie sessionCookie(String value) {
		return ResponseCookie.from(cookie, value)
			.httpOnly(true)
			.sameSite("Strict")
			.path("/")
			.maxAge(REMEMBERED)
			.build();
	}

	/**
	 * The cookie's name, with the port: browsers keep cookies per host, not per port, so that two clients on
	 * one machine would otherwise take each other's cookie.
	 */
	static String cookie(int port) {
		return "bestnode-ui-" + port;
	}

	String cookie() {
		return cookie;
	}

	/**
	 * Sets the names the UI answers to once it listens: the loopback names, and beyond loopback the machine's name
	 * and addresses and the configured names; each with the port.
	 */
	void bound(int port, Collection<String> names) {
		Set<String> changed = new HashSet<>(withPort(List.of("localhost", "127.0.0.1", "::1"), port));
		changed.addAll(withPort(names, port));
		hosts = Set.copyOf(changed);
		cookie = cookie(port);
	}

	/** Whether a {@code Host} header names the UI. */
	boolean allowedHost(String host) {
		return host != null && hosts.contains(host.strip().toLowerCase(Locale.ROOT));
	}

	/** Whether an {@code Origin} header is the UI itself, as reached through this {@code Host}. */
	static boolean sameOrigin(String origin, String host) {
		if (origin == null || host == null) {
			return false;
		}
		try {
			URI uri = new URI(origin);
			return "http".equals(uri.getScheme()) && uri.getRawAuthority() != null
					&& uri.getRawAuthority().equalsIgnoreCase(host.strip()) && (uri.getRawPath() == null
							|| uri.getRawPath().isEmpty());
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

	boolean validSession(String cookie) {
		String current = session;
		return cookie != null && current != null && equal(cookie, current);
	}

	/** Whether this address gave too many wrong keys recently. */
	boolean refused(String address) {
		Deque<Instant> attempts = wrongKeys.get(address);
		if (attempts == null) {
			return false;
		}
		synchronized (attempts) {
			prune(attempts);
			if (attempts.isEmpty()) {
				wrongKeys.remove(address, attempts);
			}
			return attempts.size() >= WRONG_KEYS_ALLOWED;
		}
	}

	private void prune(Deque<Instant> attempts) {
		Instant since = clock.instant().minus(WINDOW);
		while (!attempts.isEmpty() && attempts.peekFirst().isBefore(since)) {
			attempts.pollFirst();
		}
	}

	/** Checks a key; a wrong one counts against the address. */
	boolean checkKey(String candidate, String address) {
		if (candidate != null && equal(candidate, key)) {
			return true;
		}
		if (wrongKeys.size() >= ADDRESSES_KEPT) {
			wrongKeys.forEach((other, earlier) -> {
				synchronized (earlier) {
					prune(earlier);
					if (earlier.isEmpty()) {
						wrongKeys.remove(other, earlier);
					}
				}
			});
		}
		// added under the deque's lock inside compute, so that a concurrent removal cannot drop the attempt
		wrongKeys.compute(address, (ignored, earlier) -> {
			Deque<Instant> attempts = earlier == null ? new ArrayDeque<>() : earlier;
			synchronized (attempts) {
				attempts.addLast(clock.instant());
			}
			return attempts;
		});
		return false;
	}

	private static Set<String> withPort(Collection<String> names, int port) {
		Set<String> result = new HashSet<>();
		for (String name : names) {
			String lower = name.strip().toLowerCase(Locale.ROOT);
			if (lower.isEmpty()) {
				continue;
			}
			// an IPv6 address goes in brackets in a Host header
			boolean ipv6 = lower.contains(":") && !lower.startsWith("[");
			result.add((ipv6 ? "[" + lower + "]" : lower) + ":" + port);
		}
		return result;
	}

	/** The text of an address as it appears in a URL. */
	static String urlHost(InetAddress address) {
		String text = address.getHostAddress();
		int zone = text.indexOf('%');
		text = zone < 0 ? text : text.substring(0, zone);
		return text.contains(":") ? "[" + text + "]" : text;
	}

	private static boolean equal(String a, String b) {
		return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
	}

	private static String random() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}
}
