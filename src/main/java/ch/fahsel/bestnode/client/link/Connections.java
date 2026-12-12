package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.settings.ClientSettings;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.settings.SettingsNotFoundException;
import java.time.Clock;
import java.util.List;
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
 * process. One server at a time; a lost connection is not reconnected.
 */
@Component
public class Connections implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(Connections.class);

	/** Close codes with which a server says it does not take this client (ADR 0005, F02, F09). */
	private static final List<Integer> REFUSALS = List.of(4001, 4002, 4003, 4004);

	private final ServerLink link;

	private final Settings settings;

	private final ServerProperties legacy;

	private final Clock clock;

	private final Sinks.Many<Command> commands = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<ConnectionState> states = Sinks.many().replay().latest();

	private final AtomicReference<ConnectionState> state;

	private final AtomicReference<Sinks.Empty<Void>> drain = new AtomicReference<>(Sinks.empty());

	private volatile Disposable running;

	private volatile boolean started;

	public Connections(ServerLink link, Settings settings, ServerProperties legacy) {
		this.link = link;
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
		if (state.get().active()) {
			throw new SettingsConflictException("the client is " + state.get().phase().name().toLowerCase()
					+ " to " + state.get().server() + "; only one server at a time");
		}
		drain.set(Sinks.empty());
		set(new ConnectionState(id, ConnectionState.Phase.CONNECTING, clock.instant(), null, null, null, null));
		emit(new Command(server, true));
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
					current.software(), current.protocol(), null, null));
			drain.get().tryEmitEmpty();
			return;
		}
		LOG.info("Disconnecting from {}", current.server());
		set(ConnectionState.offline(current.server(), clock.instant(), "disconnected"));
		emit(new Command(null, false));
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
		ServersProperties.Server server = command.server();
		LOG.info("Connecting to {} ({})", server.id(), server.url());
		return link.connect(server, drain.get().asMono(), event -> {
			switch (event) {
				case ServerLink.Event.SignedIn signedIn -> update(server.id(), current -> new ConnectionState(server.id(),
						current.phase() == ConnectionState.Phase.DISCONNECTING ? current.phase()
								: ConnectionState.Phase.CONNECTED,
						clock.instant(), signedIn.software(), signedIn.protocol(), null, null));
				case ServerLink.Event.Closed closed -> closed(server.id(), closed.status());
			}
		}).doOnSuccess(done -> finished(server.id(), null))
			.doOnError(error -> finished(server.id(), error))
			.onErrorComplete()
			.flux();
	}

	private void closed(String id, CloseStatus status) {
		update(id, current -> {
			if (current.phase() == ConnectionState.Phase.DISCONNECTING && status.getCode() == CloseStatus.NORMAL.getCode()) {
				return ConnectionState.offline(id, clock.instant(), "disconnected after the running games");
			}
			ConnectionState.Phase phase = REFUSALS.contains(status.getCode()) ? ConnectionState.Phase.REFUSED
					: ConnectionState.Phase.LOST;
			return new ConnectionState(id, phase, clock.instant(), current.software(), current.protocol(),
					status.getCode(), status.getReason() == null ? "the server closed the connection" : status.getReason());
		});
	}

	private void finished(String id, Throwable error) {
		update(id, current -> {
			if (!current.active()) {
				return current;
			}
			if (current.phase() == ConnectionState.Phase.DISCONNECTING && error == null) {
				return ConnectionState.offline(id, clock.instant(), "disconnected after the running games");
			}
			String reason = error == null ? "the connection ended" : String.valueOf(error.getMessage());
			LOG.warn("The connection to {} is lost: {}", id, reason);
			return new ConnectionState(id, ConnectionState.Phase.LOST, clock.instant(), current.software(),
					current.protocol(), null, reason);
		});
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

	private record Command(ServersProperties.Server server, boolean connect) {
	}
}
