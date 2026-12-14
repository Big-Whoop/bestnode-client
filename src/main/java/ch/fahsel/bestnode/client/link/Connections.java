package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.CloseStatus;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Connects to the server the user chose, and only then (F10): the client starts offline. Each connect or
 * disconnect is a command; the commands are one stream, subscribed in {@link #start()}, that switches to a new
 * connection for each connect, so that a disconnect cancels the connection and that cancel ends every engine
 * process. One server at a time.
 *
 * <p>Once a connection made by hand has been signed in, a lost connection is reconnected by itself (F06, server
 * ADR 0021): at once, then with the {@link Backoff}, until it is signed in again or the user disconnects. Not after
 * a disconnect, a refusal or an incompatible protocol. The games and their engines are kept across a lost connection
 * (F12, server ADR 0022): they belong to the connect by hand, its {@link ServerLink.Table}, and end with it.
 */
@Component
public class Connections implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(Connections.class);

	/**
	 * Close codes with which a server says it does not take this client (ADR 0005, F02, F09), and 4005: another
	 * client signed in with this name and replaced this connection (F06), which reconnecting would only replace
	 * in turn.
	 */
	private static final List<Integer> REFUSALS = List.of(4000, 4001, 4002, 4003, 4004, 4005);

	private final ServerLink link;

	private final DeviceAuthorization authorization;

	private final Settings settings;

	private final ServerProperties legacy;

	private final Clock clock;

	private final Sinks.Many<Command> commands = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<ConnectionState> states = Sinks.many().replay().latest();

	private final AtomicReference<ConnectionState> state;

	private final AtomicReference<Sinks.Empty<Void>> drain = new AtomicReference<>(Sinks.empty());

	private volatile Disposable running;

	private volatile boolean started;

	public Connections(ServerLink link, DeviceAuthorization authorization, Settings settings, ServerProperties legacy) {
		this.link = link;
		this.authorization = authorization;
		this.settings = settings;
		this.legacy = legacy;
		this.clock = Clock.systemUTC();
		this.state = new AtomicReference<>(ConnectionState.offline(null, clock.instant(), null));
		states.tryEmitNext(state.get());
	}

	@Override
	public void start() {
		started = true;
		running = takeOverLegacyServer()
			.thenMany(commands.asFlux().switchMap(this::run))
			.subscribe(ignored -> {
			}, error -> LOG.error("Connecting failed: {}", error.getMessage(), error));
	}

	@Override
	public void stop() {
		started = false;
		Disposable subscription = running;
		if (subscription != null) {
			subscription.dispose();
		}
	}

	@Override
	public boolean isRunning() {
		return started;
	}

	/**
	 * Connects to the server with this id.
	 *
	 * @throws SettingsNotFoundException when there is none
	 * @throws SettingsConflictException when the client is connected or connecting
	 */
	public synchronized void connect(String id) {
		ServersProperties.Server server = settings.current().server(id)
			.orElseThrow(() -> new SettingsNotFoundException("no server with the id " + id));
		start(server, server.token() == null);
	}

	/**
	 * Asks the server with this id for a new token, which the user approves in the browser, and connects with it
	 * (F05): what Connect does for a server without a token, and "Authorize again" after a refused token.
	 *
	 * @throws SettingsNotFoundException when there is none
	 * @throws SettingsConflictException when the client is connected or connecting
	 */
	public synchronized void authorize(String id) {
		ServersProperties.Server server = settings.current().server(id)
			.orElseThrow(() -> new SettingsNotFoundException("no server with the id " + id));
		start(server, true);
	}

	/**
	 * Signs in on the server with this id without connecting (F25's setup wizard): asks for a new token, which the
	 * user approves in the browser, and saves it; the state is then offline with the account. A server without
	 * accounts takes the client by its name.
	 *
	 * @throws SettingsNotFoundException when there is none
	 * @throws SettingsConflictException when the client is connected or connecting
	 */
	public synchronized void signIn(String id) {
		ServersProperties.Server server = settings.current().server(id)
			.orElseThrow(() -> new SettingsNotFoundException("no server with the id " + id));
		start(server, true, true);
	}

	private void start(ServersProperties.Server server, boolean authorize) {
		start(server, authorize, false);
	}

	private void start(ServersProperties.Server server, boolean authorize, boolean signInOnly) {
		if (state.get().active()) {
			throw new SettingsConflictException("the client is " + state.get().phase().name().toLowerCase()
					+ " to " + state.get().server() + "; only one server at a time");
		}
		drain.set(Sinks.empty());
		set(new ConnectionState(server.id(), ConnectionState.Phase.CONNECTING, clock.instant(), null, null, null, null));
		emit(new Command(server, true, authorize, signInOnly));
	}

	/**
	 * Disconnects: at once, which loses the running games by abandonment, or after them, refusing new ones.
	 * Without a connection it does nothing.
	 */
	public synchronized void disconnect(boolean afterGames) {
		ConnectionState current = state.get();
		if (!current.active()) {
			return;
		}
		if (afterGames && current.phase() == ConnectionState.Phase.DISCONNECTING) {
			return; // already waiting for the games; only "now" changes that
		}
		// while connecting no game can run yet, so after the games is now
		if (afterGames && current.phase() == ConnectionState.Phase.CONNECTED) {
			LOG.info("Disconnecting from {} after the running games", current.server());
			set(new ConnectionState(current.server(), ConnectionState.Phase.DISCONNECTING, clock.instant(),
					current.software(), current.protocol(), null, null).withAccount(current.account()));
			drain.get().tryEmitEmpty();
			return;
		}
		LOG.info("Disconnecting from {}", current.server());
		set(ConnectionState.offline(current.server(), clock.instant(),
				current.phase() == ConnectionState.Phase.AUTHORIZING ? "the authorization was cancelled" : "disconnected"));
		emit(new Command(null, false, false, false));
	}

	/** Whether the client is connected, connecting or disconnecting to the server with this id. */
	public boolean holds(String id) {
		ConnectionState current = state.get();
		return current.active() && id.equals(current.server());
	}

	public ConnectionState state() {
		return state.get();
	}

	/** The current state, then every change. */
	public Flux<ConnectionState> states() {
		return states.asFlux();
	}

	/** The games the client plays now, whenever they change. */
	public Flux<List<ServerLink.GameView>> games() {
		return link.games();
	}

	private Flux<Void> run(Command command) {
		if (!command.connect()) {
			return Flux.empty();
		}
		if (command.authorize()) {
			return authorized(command.server()).flatMapMany(approved -> {
				if (command.signInOnly()) {
					String id = approved.server().id();
					LOG.info("Signed in on {} as {}", id, approved.account());
					update(id, current -> ConnectionState.offline(id, clock.instant(), null)
						.withAccount(approved.account()));
					return Flux.empty();
				}
				return run(new Command(approved.server(), true, false, false));
			});
		}
		// Each attempt yields the server to try next, or nothing; expand loops without nesting the attempts. The
		// games outlive each attempt and end with the last one, or with a disconnect.
		return Flux.defer(() -> {
			var tries = new Tries();
			ServerLink.Table table = link.table(command.server(), drain.get().asMono());
			Flux<Void> attempts = Mono.just(command.server())
				.expand(server -> attempt(server, tries, table))
				.then()
				.doFinally(signal -> table.close())
				.flux();
			return Flux.merge(table.run(), attempts);
		});
	}

	/**
	 * The server with a token the user approved in the browser, written to the settings file; the server as it is
	 * when it takes clients without a token (no accounts); empty when the authorization ended without one.
	 */
	private Mono<Approved> authorized(ServersProperties.Server server) {
		String id = server.id();
		String name = server.name() != null ? server.name() : "client";
		return authorization.authorize(server, name, code -> update(id, current -> current.active()
				? ConnectionState.authorizing(id, clock.instant(), code) : current))
			.flatMap(token -> settings.update(current -> current.server(id)
					.map(stored -> current.withServer(id, new ServersProperties.Server(id, stored.url(), stored.name(),
							token.token(), stored.connectTimeout())))
					.orElse(current))
				.doOnNext(changed -> LOG.info("{} approved this client as {}; its token is in {}", id, token.name(),
						settings.file()))
				.flatMap(changed -> Mono.justOrEmpty(changed.server(id)).map(stored -> new Approved(stored, token.name()))))
			.doOnNext(approved -> update(id, current -> new ConnectionState(id, ConnectionState.Phase.CONNECTING,
					clock.instant(), null, null, null, null)))
			.switchIfEmpty(Mono.defer(() -> {
				if (server.name() == null) {
					update(id, current -> ConnectionState.offline(id, clock.instant(),
							"the server gives no tokens; set the client's name to connect"));
					return Mono.empty();
				}
				// no accounts: the server takes the client by its name
				return Mono.just(new Approved(server, server.name()));
			}).filter(ignored -> state.get().active() && id.equals(state.get().server())))
			.onErrorResume(error -> {
				LOG.warn("Authorizing with {} ended: {}", id, error.getMessage());
				update(id, current -> ConnectionState.offline(id, clock.instant(),
						error instanceof DeviceAuthorization.AuthorizationEndedException ? error.getMessage()
								: "the server could not be reached: " + error.getMessage()));
				return Mono.empty();
			});
	}

	/** One connection to the server; when it ends, the server to connect to again, if the client reconnects. */
	private Mono<ServersProperties.Server> attempt(ServersProperties.Server server, Tries tries,
			ServerLink.Table table) {
		LOG.info("Connecting to {} ({})", server.id(), server.url());
		tries.begin();
		return link.connect(server, table, event -> {
			switch (event) {
				case ServerLink.Event.SignedIn signedIn -> {
					tries.signedIn();
					update(server.id(), current -> new ConnectionState(server.id(),
							current.phase() == ConnectionState.Phase.DISCONNECTING ? current.phase()
									: ConnectionState.Phase.CONNECTED,
							clock.instant(), signedIn.software(), signedIn.protocol(), null, null)
						.withAccount(signedIn.account()));
				}
				case ServerLink.Event.Closed closed -> {
					tries.closed(closed.status());
					if (REFUSALS.contains(closed.status().getCode())) {
						LOG.error("{} refused the client: {} {}", server.id(), closed.status().getCode(),
								closed.status().getReason());
					}
				}
			}
		})
			.then(Mono.<Optional<Throwable>>fromSupplier(Optional::empty))
			.onErrorResume(error -> Mono.just(Optional.of(error)))
			.flatMap(error -> after(server.id(), tries, error.orElse(null)));
	}

	/** After a connection ended: the state it leaves, and the server of the next attempt after its wait. */
	private Mono<ServersProperties.Server> after(String id, Tries tries, Throwable error) {
		Duration wait = ended(id, tries, error);
		if (wait == null) {
			return Mono.empty();
		}
		return Mono.delay(wait).then(Mono.defer(() -> {
			Optional<ServersProperties.Server> server = settings.current().server(id);
			return reconnecting(id, server.isPresent()) ? Mono.justOrEmpty(server) : Mono.empty();
		}));
	}

	/** The state after a connection ended; the wait before the next attempt, or null when there is none. */
	private synchronized Duration ended(String id, Tries tries, Throwable error) {
		ConnectionState current = state.get();
		if (!id.equals(current.server()) || !current.active()) {
			return null; // disconnected by the user
		}
		Integer code = tries.code();
		String why = tries.why(error);
		if (current.phase() == ConnectionState.Phase.DISCONNECTING) {
			if (error == null && (code == null || code == CloseStatus.NORMAL.getCode())) {
				set(ConnectionState.offline(id, clock.instant(), "disconnected after the running games"));
			}
			else {
				lost(current, code, why);
			}
			return null;
		}
		if (code != null && REFUSALS.contains(code)) {
			set(new ConnectionState(id, ConnectionState.Phase.REFUSED, clock.instant(), current.software(),
					current.protocol(), code, tries.reason() == null ? "the server closed the connection" : tries.reason()));
			return null;
		}
		if (error instanceof ServerLink.IncompatibleServerException || !tries.everSignedIn()) {
			lost(current, code, why);
			return null;
		}
		int attempt = tries.next();
		Duration wait = Backoff.before(attempt, ThreadLocalRandom.current().nextDouble());
		LOG.warn("The connection to {} is lost ({}); reconnecting, attempt {} in {} ms", id, why, attempt,
				wait.toMillis());
		set(new ConnectionState(id, ConnectionState.Phase.RECONNECTING, clock.instant(), current.software(),
				current.protocol(), code, why, attempt, clock.instant().plus(wait)));
		return wait;
	}

	private void lost(ConnectionState current, Integer code, String why) {
		LOG.warn("The connection to {} is lost: {}", current.server(), why);
		set(new ConnectionState(current.server(), ConnectionState.Phase.LOST, clock.instant(), current.software(),
				current.protocol(), code, why));
	}

	/** Whether the client still reconnects to this server; the attempt then runs. */
	private synchronized boolean reconnecting(String id, boolean known) {
		ConnectionState current = state.get();
		if (!id.equals(current.server()) || current.phase() != ConnectionState.Phase.RECONNECTING) {
			return false;
		}
		if (!known) {
			lost(current, null, "the server is no longer in the settings");
			return false;
		}
		set(new ConnectionState(id, ConnectionState.Phase.RECONNECTING, current.since(), current.software(),
				current.protocol(), current.code(), current.reason(), current.attempt(), null));
		return true;
	}

	/** Changes the state if it is still about this server. */
	private synchronized void update(String id, UnaryOperator<ConnectionState> change) {
		ConnectionState current = state.get();
		if (id.equals(current.server())) {
			set(change.apply(current));
		}
	}

	private synchronized void set(ConnectionState changed) {
		state.set(changed);
		states.tryEmitNext(changed);
	}

	private synchronized void emit(Command command) {
		commands.tryEmitNext(command);
	}

	/** {@code bestnode.server.url} of F02 becomes the server {@code default}, once; the client does not connect. */
	private Mono<ClientSettings> takeOverLegacyServer() {
		if (legacy.url() == null || settings.current().server("default").isPresent()) {
			return Mono.empty();
		}
		var server = new ServersProperties.Server("default", legacy.url(), legacy.name(), legacy.token(),
				legacy.connectTimeout());
		return settings.update(current -> current.server("default").isPresent() ? current : current.withServer(server))
			.doOnNext(changed -> LOG.info("bestnode.server.url {} is now the server \"default\" in {}", legacy.url(),
					settings.file()))
			.onErrorResume(IllegalArgumentException.class, ex -> {
				LOG.warn("bestnode.server cannot be taken over: {}", ex.getMessage());
				return Mono.empty();
			});
	}

	/** Connect (after asking for a token first, with {@code authorize}) or disconnect. */
	/**
	 * @param signInOnly whether the authorization ends it, without connecting (F25)
	 */
	private record Command(ServersProperties.Server server, boolean connect, boolean authorize, boolean signInOnly) {
	}

	/** A server the client may connect to, and the name it plays under there. */
	private record Approved(ServersProperties.Server server, String account) {
	}

	/**
	 * The attempts of one connect by hand, which lives in its subscription: whether it was ever signed in, the
	 * attempt to reconnect, and how the last connection was closed.
	 */
	private static final class Tries {

		private boolean everSignedIn;

		private int attempt;

		private CloseStatus status;

		synchronized void begin() {
			status = null;
		}

		synchronized void signedIn() {
			everSignedIn = true;
			attempt = 0;
		}

		synchronized void closed(CloseStatus closed) {
			status = closed;
		}

		synchronized boolean everSignedIn() {
			return everSignedIn;
		}

		synchronized int next() {
			return ++attempt;
		}

		synchronized Integer code() {
			return status == null ? null : status.getCode();
		}

		synchronized String reason() {
			return status == null ? null : status.getReason();
		}

		synchronized String why(Throwable error) {
			if (error != null) {
				return String.valueOf(error.getMessage());
			}
			if (status != null) {
				String reason = status.getReason();
				return "closed with " + status.getCode() + (reason == null || reason.isBlank() ? "" : " " + reason);
			}
			return "the connection ended";
		}
	}
}
