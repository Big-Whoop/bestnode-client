package ch.fahsel.bestnode.client.reactive;

import ch.fahsel.bestnode.client.reactive.dbus.OpenUri;
import ch.fahsel.bestnode.client.reactive.dbus.PortalRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.exceptions.DBusExecutionException;
import org.freedesktop.dbus.interfaces.DBusSigHandler;
import org.freedesktop.dbus.types.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Opens an address with the desktop's own handler through the XDG desktop portal, {@code
 * org.freedesktop.portal.OpenURI}, on the session D-Bus (ADR 1007). On Linux, Java's {@code Desktop} opens a browser
 * only when its runtime finds GTK; the packaged runtime of the AppImage does not on every distribution, while the
 * portal runs on every current desktop. It speaks D-Bus through dbus-java, like the tray icon (ADR 1008), and starts no
 * process. Connecting and calling block: {@link LocalMachine} subscribes on its virtual threads.
 */
final class DesktopPortal {

	/** Whether the portal opened the address; else why not, for the log. */
	record Answer(boolean opened, String reason) {
	}

	private static final Logger LOG = LoggerFactory.getLogger(DesktopPortal.class);

	/** The token that names the portal's request; unique per connection, which is all the portal asks. */
	private static final String TOKEN = "bestnode";

	private DesktopPortal() {
	}

	/**
	 * The session bus's socket from {@code DBUS_SESSION_BUS_ADDRESS}, else the usual {@code $XDG_RUNTIME_DIR/bus}.
	 * Empty when neither names a socket file: abstract sockets, which only old setups use, are not supported.
	 */
	static Optional<Path> sessionBus(Map<String, String> environment) {
		String address = environment.get("DBUS_SESSION_BUS_ADDRESS");
		if (address != null) {
			for (String entry : address.split(";")) {
				if (!entry.startsWith("unix:")) {
					continue;
				}
				for (String pair : entry.substring("unix:".length()).split(",")) {
					if (pair.startsWith("path=")) {
						return Optional.of(Path.of(unescape(pair.substring("path=".length()))));
					}
				}
			}
		}
		String runtime = environment.get("XDG_RUNTIME_DIR");
		if (runtime != null && !runtime.isBlank()) {
			Path bus = Path.of(runtime, "bus");
			if (Files.exists(bus)) {
				return Optional.of(bus);
			}
		}
		return Optional.empty();
	}

	/**
	 * Asks the portal on the bus at the address ({@code unix:path=...}) to open the web UI's address, and answers once
	 * the portal responded: it may first ask the user for the application. Cancelling closes the connection, which
	 * also ends the portal's request. Every failure is an answer, so that a cancel leaves no error behind.
	 */
	static Mono<Answer> open(String bus, URI address) {
		return Mono.create(sink -> {
			DBusConnection connection;
			try {
				connection = DBusConnectionBuilder.forAddress(bus).withShared(false).build();
			}
			catch (DBusException | RuntimeException ex) {
				sink.success(new Answer(false, "the session bus could not be reached: " + ex.getMessage()));
				return;
			}
			catch (LinkageError ex) {
				sink.success(new Answer(false, DBusRuntime.missing(ex)));
				return;
			}
			// the response's signal and the call's return both can bring the answer, or the closed connection's error
			// follows it: the first one counts, and none after a cancel
			AtomicBoolean answered = new AtomicBoolean();
			sink.onDispose(() -> {
				answered.set(true);
				close(connection);
			});
			ask(connection, address, answer -> {
				if (answered.compareAndSet(false, true)) {
					sink.success(answer);
				}
			});
		});
	}

	private static void ask(DBusConnection connection, URI address, Consumer<Answer> answers) {
		// the request's path, as the portal names it from the client's bus name and the token; its return names the
		// path it actually uses, and its response may come before that return
		AtomicReference<String> request = new AtomicReference<>(requestPath(connection.getUniqueName()));
		Map<String, Long> responses = new ConcurrentHashMap<>();
		DBusSigHandler<PortalRequest.Response> handler = response -> {
			responses.put(response.getPath(), response.code());
			if (response.getPath().equals(request.get())) {
				answers.accept(answer(response.code()));
			}
		};
		try {
			connection.addSigHandler(PortalRequest.Response.class, handler);
			OpenUri portal = connection.getRemoteObject(OpenUri.NAME, OpenUri.PATH, OpenUri.class);
			DBusPath path = portal.openUri("", address.toString(), Map.of("handle_token", new Variant<>(TOKEN)));
			request.set(path.getPath());
			Long early = responses.get(path.getPath());
			if (early != null) {
				answers.accept(answer(early));
			}
		}
		catch (DBusExecutionException ex) {
			// the bus's error, e.g. ServiceUnknown when no portal runs
			answers.accept(new Answer(false, ex.getClass().getSimpleName() + ": " + ex.getMessage()));
		}
		catch (DBusException | RuntimeException ex) {
			answers.accept(new Answer(false, "the portal could not be asked: " + ex.getMessage()));
		}
	}

	private static Answer answer(long code) {
		return code == 0 ? new Answer(true, "")
				: new Answer(false, code == 1 ? "the user cancelled" : "the portal could not open it");
	}

	private static void close(DBusConnection connection) {
		try {
			connection.close();
		}
		catch (IOException | RuntimeException ex) {
			LOG.debug("The connection to the desktop portal did not close cleanly", ex);
		}
	}

	/** The path the portal gives the request of the client with the bus name, by the portal's documented scheme. */
	static String requestPath(String name) {
		String sender = (name.startsWith(":") ? name.substring(1) : name).replace('.', '_');
		return "/org/freedesktop/portal/desktop/request/" + sender + "/" + TOKEN;
	}

	private static String unescape(String value) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c == '%' && i + 2 < value.length()) {
				bytes.write(HexFormat.fromHexDigits(value, i + 1, i + 3));
				i += 2;
			}
			else {
				bytes.write(c);
			}
		}
		return bytes.toString(StandardCharsets.UTF_8);
	}
}
