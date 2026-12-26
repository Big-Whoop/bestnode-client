package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import ch.fahsel.bestnode.protocol.Maintenance;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
 *
 * <p>A server's scheduled update (F27, server ADR 0046) is kept as a {@link MaintenanceNotice}, also in a file next
 * to the settings, so that it outlasts the client's own update and a restart: from T until {@code reconnectAt} the
 * client does not connect to that server, neither to reconnect nor for a connect by hand or at start; it waits, then
 * tries with its backoff until it is signed in.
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

	/** The file next to the settings that keeps a server's scheduled update (F27). */
	static final String NOTICE_FILE = "server-update";

	/** Up to this much after {@code reconnectAt}, so that a server's clients do not all come back in one instant. */
	private static final Duration RECONNECT_SPREAD = Duration.ofSeconds(10);

	private final ServerLink link;

	private final DeviceAuthorization authorization;

	private final ServerAddress address;

	private final Settings settings;

	private final ServerProperties legacy;

	private final LocalMachine machine;

	private final Clock clock;

	private final AtomicReference<Optional<MaintenanceNotice>> notice = new AtomicReference<>(Optional.empty());

	private final Sinks.Many<MaintenanceNotice.View> notices = Sinks.many().replay().latest();

	private final Sinks.Many<Optional<MaintenanceNotice>> saves = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<Command> commands = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<ConnectionState> states = Sinks.many().replay().latest();

	private final AtomicReference<ConnectionState> state;

	private final AtomicReference<Sinks.Empty<Void>> drain = new AtomicReference<>(Sinks.empty());

	private volatile Disposable running;

	private volatile boolean started;

	public Connections(ServerLink link, DeviceAuthorization authorization, ServerAddress address, Settings settings,
			ServerProperties legacy, LocalMachine machine) {
		this.link = link;
		this.address = address;
		this.machine = machine;
		this.authorization = authorization;
		this.settings = settings;
		this.legacy = legacy;
		this.clock = Clock.systemUTC();
		this.state = new AtomicReference<>(ConnectionState.offline(null, clock.instant(), null));
		states.tryEmitNext(state.get());
		notices.tryEmitNext(new MaintenanceNotice.View(null));
	}

	@Override
	public void start() {
		started = true;
		Flux<Void> connecting = restoreNotice().then(takeOverLegacyServer())
			.thenMany(commands.asFlux().switchMap(this::run));
		Flux<Void> saving = saves.asFlux().concatMap(this::save);
		running = Flux.merge(connecting, saving)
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
			.orElseThrow(() -> new SettingsNotFoundException("client.noServer", "id", id));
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
			.orElseThrow(() -> new SettingsNotFoundException("client.noServer", "id", id));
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
			.orElseThrow(() -> new SettingsNotFoundException("client.noServer", "id", id));
		start(server, true, true);
	}

	private void start(ServersProperties.Server server, boolean authorize) {
		start(server, authorize, false);
	}

	private void start(ServersProperties.Server server, boolean authorize, boolean signInOnly) {
		if (state.get().active()) {
			throw new SettingsConflictException("client.oneServer", "server", state.get().server());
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
				current.phase() == ConnectionState.Phase.AUTHORIZING ? ConnectionState.CANCELLED
						: ConnectionState.DISCONNECTED));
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

	/** What a server told of its scheduled update (F27), if anything. */
	public Optional<MaintenanceNotice> notice() {
		return notice.get();
	}

	/** The notice, then every change. */
	public Flux<MaintenanceNotice.View> notices() {
		return notices.asFlux();
	}

	/**
	 * Completes once the games can be let end before a disconnect (F53): none is played, or the client is connected and
	 * none is held by a pause of the server. A disconnect while the server is away, or while it holds a game for an
	 * update, would end the games and unload their engines. A client that no longer connects need not wait.
	 */
	public Mono<Void> undisturbed() {
		Flux<Playing> playing = Flux.combineLatest(games(), link.holding(),
				(games, holding) -> new Playing(!games.isEmpty(), holding));
		return Flux.combineLatest(states(), playing, (state, now) -> !state.active() || !now.holding()
				&& (!now.games() || state.phase() == ConnectionState.Phase.CONNECTED
						|| state.phase() == ConnectionState.Phase.DISCONNECTING))
			.filter(Boolean::booleanValue)
			.next()
			.then();
	}

	/** The games the client plays now, whenever they change. */
	public Flux<List<ServerLink.GameView>> games() {
		return link.games();
	}

	private Flux<Void> run(Command command) {
		if (!command.connect()) {
			return Flux.empty();
		}
		return moved(command.server()).defaultIfEmpty(command.server())
			.flatMapMany(server -> connect(new Command(server, true, command.authorize(), command.signInOnly())));
	}

	/**
	 * The server with the address its site moved to for good, written to the settings file; empty when it did not
	 * move.
	 */
	private Mono<ServersProperties.Server> moved(ServersProperties.Server server) {
		String id = server.id();
		return address.moved(server)
			.flatMap(url -> settings.update(current -> current.server(id)
					.map(stored -> current.withServer(id, new ServersProperties.Server(id, url, stored.name(),
							stored.token(), stored.connectTimeout())))
					.orElse(current))
				.doOnNext(changed -> LOG.info("{} moved from {} to {}; the new address is in {}", id, server.url(), url,
						settings.file()))
				.flatMap(changed -> Mono.justOrEmpty(changed.server(id)))
				.onErrorResume(error -> {
					// the old address is the one that moved: connect to the new one all the same
					LOG.warn("{} moved from {} to {}, which could not be saved: {}", id, server.url(), url,
							error.getMessage());
					return Mono.just(new ServersProperties.Server(id, url, server.name(), server.token(),
							server.connectTimeout()));
				}));
	}

	private Flux<Void> connect(Command command) {
		if (command.authorize()) {
			return authorized(command.server()).flatMapMany(approved -> {
				if (command.signInOnly()) {
					String id = approved.server().id();
					LOG.info("Signed in on {} as {}", id, approved.account());
					update(id, current -> ConnectionState.offline(id, clock.instant(), null)
						.withAccount(approved.account()));
					return Flux.empty();
				}
				return connect(new Command(approved.server(), true, false, false));
			});
		}
		// Each attempt yields the server to try next, or nothing; expand loops without nesting the attempts. The
		// games outlive each attempt and end with the last one, or with a disconnect.
		return Flux.defer(() -> {
			var tries = new Tries();
			ServerLink.Table table = link.table(command.server(), drain.get().asMono());
			Flux<Void> attempts = first(command.server(), tries)
				.expand(server -> attempt(server, tries, table))
				.then()
				.doFinally(signal -> table.close())
				.flux();
			return Flux.merge(table.run(), attempts);
		});
	}

	/**
	 * The server of the first attempt: at once, or, while the server updates (F27), at {@code reconnectAt}; such an
	 * attempt is retried with the backoff even before the client was ever signed in, since the server may still start.
	 */
	private Mono<ServersProperties.Server> first(ServersProperties.Server server, Tries tries) {
		Duration hold = hold(server.id());
		if (hold == null) {
			return Mono.just(server);
		}
		tries.patient();
		String id = server.id();
		LOG.info("{} updates; connecting from {} on", id, clock.instant().plus(hold));
		update(id, current -> new ConnectionState(id, ConnectionState.Phase.RECONNECTING, clock.instant(), null, null,
				null, "the server updates", 1, clock.instant().plus(hold)));
		return Mono.delay(hold).flatMap(tick -> reconnecting(id, true) ? Mono.just(server) : Mono.empty());
	}

	/** How long a connect to this server waits for its update (F27); null when it need not. */
	private Duration hold(String id) {
		Instant now = clock.instant();
		return notice.get()
			.filter(known -> known.holds(id, now))
			.map(known -> Duration.between(now, known.reconnectAt())
				.plusMillis(ThreadLocalRandom.current().nextLong(RECONNECT_SPREAD.toMillis() + 1)))
			.orElse(null);
	}

	/** A server's {@code maintenance}: kept, stored and shown; a cancelled update forgets it. */
	private synchronized void notice(String id, Maintenance message) {
		Optional<MaintenanceNotice> changed = MaintenanceNotice.of(id, message);
		if (changed.isEmpty() && notice.get().filter(known -> !known.server().equals(id)).isPresent()) {
			return; // another server's cancel does not touch what this one was told
		}
		keep(changed);
	}

	/**
	 * Forgets what this server told before, once it signed the client in again: a 0.15 server tells a scheduled
	 * update again after the sign-in, and says nothing when there is none (cancelled while the client was away, or
	 * done).
	 */
	private synchronized void signedIn(String id, String protocol) {
		if (notice.get().filter(known -> known.server().equals(id)).isPresent() && knowsMaintenance(protocol)) {
			keep(Optional.empty());
		}
	}

	private static boolean knowsMaintenance(String protocol) {
		String[] parts = protocol == null ? new String[0] : protocol.split("\\.");
		try {
			return parts.length == 2 && (Integer.parseInt(parts[0]) > 0
					|| Integer.parseInt(parts[1]) >= Maintenance.SINCE_MINOR);
		}
		catch (NumberFormatException ex) {
			return false;
		}
	}

	private void keep(Optional<MaintenanceNotice> changed) {
		notice.set(changed);
		notices.tryEmitNext(new MaintenanceNotice.View(changed.orElse(null)));
		saves.tryEmitNext(changed);
	}

	/** The stored notice of an update, while its {@code reconnectAt} is still ahead. */
	private Mono<Void> restoreNotice() {
		return machine.read(noticeFile())
			.map(stored -> stored.flatMap(MaintenanceNotice::parse)
				.filter(known -> known.reconnectAt().isAfter(clock.instant())))
			.doOnNext(stored -> stored.ifPresent(known -> {
				LOG.info("{} updates at {}; the client connects to it from {} on", known.server(), known.at(),
						known.reconnectAt());
				notice.set(stored);
				notices.tryEmitNext(new MaintenanceNotice.View(known));
			}))
			.onErrorResume(error -> {
				LOG.warn("The stored server update cannot be read: {}", error.getMessage());
				return Mono.empty();
			})
			.then();
	}

	private Mono<Void> save(Optional<MaintenanceNotice> changed) {
		Path file = noticeFile();
		return (changed.isPresent() ? machine.mark(file, changed.get().stored()).then() : machine.deleteTree(file))
			.onErrorResume(error -> {
				LOG.warn("The server update cannot be stored in {}: {}", file, error.getMessage());
				return Mono.empty();
			});
	}

	private Path noticeFile() {
		return settings.file().toAbsolutePath().resolveSibling(NOTICE_FILE);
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
					if (!tries.told()) {
						signedIn(server.id(), signedIn.protocol());
					}
					update(server.id(), current -> new ConnectionState(server.id(),
							current.phase() == ConnectionState.Phase.DISCONNECTING ? current.phase()
									: ConnectionState.Phase.CONNECTED,
							clock.instant(), signedIn.software(), signedIn.protocol(), null, null)
						.withAccount(signedIn.account()));
				}
				case ServerLink.Event.Notice told -> {
					tries.tell();
					notice(server.id(), told.message());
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
		if (error instanceof ServerLink.IncompatibleServerException || !tries.retries()) {
			lost(current, code, why);
			return null;
		}
		int attempt = tries.next();
		Duration wait = Backoff.before(attempt, ThreadLocalRandom.current().nextDouble());
		Duration hold = hold(id);
		if (hold != null && hold.compareTo(wait) > 0) {
			// the server updates (F27): no attempt before reconnectAt
			LOG.info("{} updates; reconnecting from {} on", id, clock.instant().plus(hold));
			set(new ConnectionState(id, ConnectionState.Phase.RECONNECTING, clock.instant(), current.software(),
					current.protocol(), code, "the server updates", attempt, clock.instant().plus(hold)));
			return hold;
		}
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

	/** Whether games are played now, and whether any of them is held by the server. */
	private record Playing(boolean games, boolean holding) {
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

		private boolean patient;

		private boolean told;

		private int attempt;

		private CloseStatus status;

		synchronized void begin() {
			status = null;
			told = false;
		}

		/** This connection was told of a scheduled update (F27), also before its sign-in. */
		synchronized void tell() {
			told = true;
		}

		synchronized boolean told() {
			return told;
		}

		synchronized void signedIn() {
			everSignedIn = true;
			attempt = 0;
		}

		synchronized void closed(CloseStatus closed) {
			status = closed;
		}

		/** The first attempt waited for a server's update (F27): it is retried like a lost connection. */
		synchronized void patient() {
			patient = true;
		}

		synchronized boolean retries() {
			return everSignedIn || patient;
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
