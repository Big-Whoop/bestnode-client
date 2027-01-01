package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.ShownNames;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.BestMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hold;
import ch.fahsel.bestnode.protocol.Maintenance;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.LimitsChange;
import ch.fahsel.bestnode.protocol.LimitsCheck;
import ch.fahsel.bestnode.protocol.LimitsImpact;
import ch.fahsel.bestnode.protocol.LimitsState;
import ch.fahsel.bestnode.protocol.Message;
import ch.fahsel.bestnode.protocol.Ping;
import ch.fahsel.bestnode.protocol.Pong;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.ProtocolVersion;
import ch.fahsel.bestnode.protocol.SeatMessage;
import ch.fahsel.bestnode.protocol.TimeControl;
import ch.fahsel.bestnode.protocol.Version;
import io.netty.channel.ChannelOption;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.http.client.HttpClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The connections to a server of one connect by hand, and the games played over them (F06, F12). A {@link Table}
 * lives from the connect until the user disconnects or the client gives up: it plays the seats the server assigns
 * with {@link Games} and keeps them, with their engines, across a lost connection. Each connection describes the
 * announced engines on the first connect (handshake, options, quit), sends {@code hello} and, after the server's
 * {@code hello}, the engines' descriptions and footprints with the client's hard limits (F22, ADR 0035 of bestnode-server). It answers pings
 * at once, and ends the connection when nothing, not even a ping, came for {@code bestnode.link.silence-timeout}: the
 * network can lose a connection without telling either side. A {@code bestmove} made while no connection holds its seat is kept and sent once the server has assigned
 * the seat again and the client has answered {@code ready}. Cancelling the table ends every engine process.
 * {@link Connections} decides when to connect (F10).
 */
@Component
public class ServerLink {

	private static final Logger LOG = LoggerFactory.getLogger(ServerLink.class);

	static final String SOFTWARE = "bestnode-client " + version();

	private final Settings settings;

	private final Games games;

	private final JsonMapper json;

	private final LocalMachine machine;

	private final LinkProperties properties;

	private final Sinks.Many<List<GameView>> playing = Sinks.many().replay().latest();

	/** How long the server may take to answer a check or a change of the limits (F44). */
	static final Duration LIMITS_TIMEOUT = Duration.ofSeconds(30);

	/** The connection the limits are checked and changed over while connected (F44), or null. */
	private final AtomicReference<Live> live = new AtomicReference<>();

	/** The server's answers to checks and changes of the limits, and its notices of the limits in force (F44). */
	private final Sinks.Many<Message> limitsAnswers = Sinks.many().multicast().directBestEffort();

	public ServerLink(Settings settings, Games games, JsonMapper json, LocalMachine machine,
			LinkProperties properties) {
		this.properties = properties;
		this.machine = machine;
		this.settings = settings;
		this.games = games;
		this.json = json;
		playing.tryEmitNext(List.of());
	}

	/**
	 * The games of one connect by hand to {@code server}. When {@code drain} completes, new assignments are answered
	 * with {@code end} and the connection is closed once the running games have ended.
	 */
	public Table table(ServersProperties.Server server, Mono<Void> drain) {
		return new Table(server, drain);
	}

	/**
	 * Connects and plays the table's games over this connection until it ends.
	 *
	 * @param events told when the server signed the client in and when it closed the connection
	 */
	public Mono<Void> connect(ServersProperties.Server server, Table table, Consumer<Event> events) {
		return settings.checkBinaries()
			.then(table.described())
			.flatMap(descriptions -> connect(server, descriptions, table, events));
	}

	/** The games played now, whenever they change. */
	public Flux<List<GameView>> games() {
		return playing.asFlux();
	}

	/** Whether any seat is held by a pause of the server, now and whenever that changes (F53). */
	public Flux<Boolean> holding() {
		return games.holding();
	}

	private Mono<Void> connect(ServersProperties.Server server, List<EngineDescription> descriptions, Table table,
			Consumer<Event> events) {
		Settings.Announcement announcement = settings.announcement(server.id());
		Limits limits = announcement.limits();
		LOG.info("Connecting to {} with {} engines ({}), at most {} threads and {} MB, auto-join {} %, pick {}{}",
				server.url(), descriptions.size(), logged(descriptions), limits.threads(), limits.memoryMb(),
				limits.autoJoinPercent(), limits.pickOrDefault().value(), announcement.lowering() == null ? ""
						: ", lowering to " + announcement.lowering().limits().threads() + " threads and "
								+ announcement.lowering().limits().memoryMb() + " MB "
								+ announcement.lowering().when().name().toLowerCase(Locale.ROOT).replace('_', ' '));
		var http = HttpClient.create()
			.resolver(machine.hostNames())
			.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) server.connectTimeout().toMillis());
		// connecting is limited by its own timeout; an upgrade that is never answered is silence, too
		Duration opening = server.connectTimeout().plus(properties.silenceTimeout());
		return Mono.defer(() -> {
			Sinks.Empty<Void> opened = Sinks.empty();
			Mono<Void> connection = new ReactorNettyWebSocketClient(http).execute(server.url(), session -> {
				opened.tryEmitEmpty();
				return session(session, server, descriptions, announcement, table, events);
			});
			Mono<Void> unanswered = opened.asMono()
				.timeout(opening)
				.onErrorMap(TimeoutException.class, ex -> new SilentServerException(opening))
				.then(Mono.never());
			return Mono.firstWithSignal(connection, unanswered);
		});
	}

	/**
	 * Asks the connected server what lowering the limits to these costs, or changes them (F44); completes with its
	 * answer, a {@code limitsImpact} or a {@code limitsState}.
	 *
	 * @param request the request with the request id it is given
	 * @throws LimitsUnavailableException (as the error) when no server that takes changed limits is connected, or it
	 *         does not answer in time
	 */
	public Mono<Message> limits(Function<UUID, Message> request) {
		return Mono.defer(() -> {
			Live now = live.get();
			if (now == null || !now.changeable()) {
				return Mono.error(new LimitsUnavailableException(now == null ? "client.notConnected" : "client.serverTooOld"));
			}
			UUID requestId = UUID.randomUUID();
			Message sent = request.apply(requestId);
			Mono<Message> answer = limitsAnswers.asFlux()
				.filter(each -> requestId.equals(requestId(each)))
				.next()
				.doOnSubscribe(subscription -> now.outbound().send(sent))
				.timeout(LIMITS_TIMEOUT)
				.onErrorMap(TimeoutException.class,
						ex -> new LimitsUnavailableException("client.noAnswer", "seconds", LIMITS_TIMEOUT.toSeconds()));
			// a raise frees room the server may assign before its answer arrives
			return sent instanceof LimitsChange change ? settings.asking(change.limits(), answer) : answer;
		});
	}

	/** Whether the client is connected to a server that takes changed limits (F44). */
	public boolean limitsChangeable() {
		Live now = live.get();
		return now != null && now.changeable();
	}

	private static UUID requestId(Message answer) {
		return switch (answer) {
			case LimitsImpact impact -> impact.requestId();
			case LimitsState state -> state.requestId();
			default -> null;
		};
	}

	private Mono<Void> session(WebSocketSession session, ServersProperties.Server server,
			List<EngineDescription> descriptions, Settings.Announcement announcement, Table table,
			Consumer<Event> events) {
		return Mono.defer(() -> {
			var outbound = new Outbound();
			outbound.send(new Hello(Version.current(), SOFTWARE, server.name(), server.token()));
			table.attach(outbound);
			Mono<Void> sending = session.send(outbound.messages().map(message -> session.textMessage(encode(message))));
			Mono<Void> receiving = session.receive()
				.timeout(properties.silenceTimeout())
				.onErrorMap(TimeoutException.class, ex -> new SilentServerException(properties.silenceTimeout()))
				.map(WebSocketMessage::getPayloadAsText)
				.concatMap(text -> receive(text, server, descriptions, announcement, outbound, table, events))
				.then();
			// Once the last game has ended while draining, every engine has quit: the connection is closed.
			Mono<Void> drained = table.played()
				.then(Mono.defer(() -> {
					if (!table.draining()) {
						return Mono.never();
					}
					LOG.info("The running games have ended; disconnecting from {}", server.url());
					return session.close(CloseStatus.NORMAL);
				}));
			Mono<Void> closed = session.closeStatus()
				.doOnNext(status -> {
					if (status.getCode() == CloseStatus.GOING_AWAY.getCode()) {
						// a scheduled update (F27) or a server going down: the client connects again by itself
						LOG.info("The server went away: {} {}", status.getCode(), status.getReason());
					}
					else if (!table.draining()) {
						LOG.error("The server closed the connection: {} {}", status.getCode(), status.getReason());
					}
					events.accept(new Event.Closed(status));
				})
				.then();
			return Mono.firstWithSignal(receiving, drained)
				.then(closed)
				.doFinally(signal -> {
					table.detach(outbound);
					outbound.complete();
					Live ended = live.get();
					if (ended != null && ended.outbound() == outbound) {
						live.compareAndSet(ended, null);
						settings.disconnected(server.id());
					}
				})
				.and(sending);
		});
	}

	private Mono<Void> receive(String text, ServersProperties.Server server, List<EngineDescription> descriptions,
			Settings.Announcement announcement, Outbound outbound, Table table, Consumer<Event> events) {
		Message message;
		try {
			message = json.readValue(text, Message.class);
		}
		catch (JacksonException ex) {
			LOG.warn("Ignoring a message from the server that cannot be read: {}", ex.getOriginalMessage());
			return Mono.empty();
		}
		switch (message) {
			case Hello hello -> {
				if (hello.protocol() == null || !ProtocolVersion.isCompatible(hello.protocol().major())) {
					throw new IncompatibleServerException("the server speaks protocol "
							+ (hello.protocol() == null ? "unknown" : hello.protocol().major() + "." + hello.protocol().minor())
							+ ", this client " + ProtocolVersion.MAJOR + "." + ProtocolVersion.MINOR);
				}
				LOG.info("Connected to {} ({})", server.url(), hello.software());
				events.accept(new Event.SignedIn(hello.software(),
						hello.protocol().major() + "." + hello.protocol().minor(), hello.name()));
				// a server before protocol 0.17 knows no lowering and keeps the limits locked while connected (F44)
				boolean changeable = hello.protocol().minor() >= LimitsCheck.SINCE_MINOR;
				Settings.Announcement announced = changeable ? announcement
						: new Settings.Announcement(settings.configuredLimits(), null);
				// the processor is part of a setup in the server's rankings (protocol 0.18, F46); older servers ignore it
				outbound.send(new Engines(withCriteria(descriptions), announced.limits(), announced.lowering(),
						settings.processor().name()));
				live.set(new Live(server.id(), outbound, changeable));
				table.signedIn();
				return settings.connected(server.id(), announced, changeable).onErrorResume(error -> {
					LOG.warn("The limits in force on {} could not be remembered: {}", server.id(), error.getMessage());
					return Mono.empty();
				});
			}
			case LimitsState state -> {
				LOG.info("{}: the limits in force are {} threads and {} MB{}", server.id(), state.current().threads(),
						state.current().memoryMb(), state.lowering() == null ? ""
								: ", lowering to " + state.lowering().limits().threads() + " threads and "
										+ state.lowering().limits().memoryMb() + " MB");
				return settings.inForce(server.id(), state).onErrorResume(error -> {
					LOG.warn("The limits in force on {} could not be remembered: {}", server.id(), error.getMessage());
					return Mono.empty();
				}).then(Mono.fromRunnable(() -> limitsAnswers.tryEmitNext(state)));
			}
			case LimitsImpact impact -> limitsAnswers.tryEmitNext(impact);
			case Ping ping -> outbound.send(new Pong(ping.nonce()));
			case Maintenance maintenance -> {
				LOG.info("{} says: update {} at {}, client {}, reconnect from {}", server.id(), maintenance.phase(),
						maintenance.at(), maintenance.client(), maintenance.reconnectAt());
				events.accept(new Event.Notice(maintenance));
			}
			case SeatMessage seat -> {
				if (!table.admit(seat, outbound)) {
					LOG.info("Refusing game {}: the client is disconnecting", seat.gameId());
					outbound.send(new End(seat.gameId(), seat.color(), null, null, "the client is disconnecting"));
				}
			}
			default -> LOG.warn("Ignoring {} from the server", message.getClass().getSimpleName());
		}
		return Mono.empty();
	}

	/**
	 * The descriptions read on the first connection, each with its engine's auto-join criteria as configured now
	 * (F21): the criteria are settings, not something the engine reports, so they are never kept with the description.
	 */
	private List<EngineDescription> withCriteria(List<EngineDescription> descriptions) {
		var current = settings.current();
		Map<String, ShownNames.Shown> shown = shownNames(descriptions);
		return descriptions.stream()
			.map(description -> new EngineDescription(description.name(), description.idName(), description.idAuthor(),
					description.options(), description.threads(), description.hashMb(),
					current.engine(description.name()).map(EngineProperties.Engine::criteria).orElse(null),
					Optional.ofNullable(shown.get(description.name())).map(ShownNames.Shown::name).orElse(null),
					description.footprint()))
			.toList();
	}

	private String logged(List<EngineDescription> descriptions) {
		Map<String, ShownNames.Shown> shown = shownNames(descriptions);
		return descriptions.stream()
			.map(description -> ShownNames.logged(shown, description.name()))
			.collect(Collectors.joining(", "));
	}

	/**
	 * The names the engines are shown under (F23), as the web UI shows them: from the current settings and the UCI
	 * names read, those of the descriptions first.
	 */
	private Map<String, ShownNames.Shown> shownNames(List<EngineDescription> descriptions) {
		Map<String, String> described = descriptions.stream()
			.filter(description -> description.idName() != null)
			.collect(Collectors.toMap(EngineDescription::name, EngineDescription::idName, (first, second) -> first));
		return ShownNames.of(settings.current().engines(),
				key -> Optional.ofNullable(described.get(key)).or(() -> games.idName(key)));
	}

	private String encode(Message message) {
		return json.writeValueAsString(message);
	}

	/**
	 * The engines announced to the server: the first {@code bestnode.limits.announced} of the enabled engines whose
	 * footprint is measured for their configuration (F22), in configuration order, or all of them; at least one.
	 */
	private List<String> announced() {
		var current = settings.current();
		List<EngineProperties.Engine> enabled = current.engines().stream()
			.filter(EngineProperties.Engine::enabled)
			.toList();
		if (enabled.isEmpty()) {
			throw new IllegalArgumentException("no engine is enabled; enable one to play for a server");
		}
		List<String> unmeasured = enabled.stream().filter(engine -> !settings.measured(engine))
			.map(EngineProperties.Engine::name).toList();
		if (!unmeasured.isEmpty()) {
			LOG.warn("Not announced, not measured for their configuration: {}", unmeasured);
		}
		List<String> names = enabled.stream().filter(settings::measured).map(EngineProperties.Engine::name).toList();
		if (names.isEmpty()) {
			throw new IllegalArgumentException(
					"no enabled engine is measured; use Measure all again on the Play tab");
		}
		names.stream().filter(name -> name.contains("/")).findFirst().ifPresent(name -> {
			throw new IllegalArgumentException(
					"bestnode.engines: the name " + name + " contains /, which a server does not accept");
		});
		Integer announced = current.limits().announced();
		int count = announced == null ? names.size() : Math.min(announced, names.size());
		if (count < names.size()) {
			LOG.info("Not announced (bestnode.limits.announced is {}): {}", count, names.subList(count, names.size()));
		}
		return List.copyOf(names.subList(0, count));
	}

	private static String version() {
		String version = ServerLink.class.getPackage().getImplementationVersion();
		return version == null ? "dev" : version;
	}

	/**
	 * The games of one connect by hand, across its connections (F12): the seats the server assigns, played by
	 * {@link Games} from the first connection until the table is closed, the engines' descriptions of the first
	 * connection, and what a seat sent while no connection held it. Made inside the connect's subscription.
	 */
	public final class Table {

		private final Mono<Void> drain;

		private final Seated seated;

		private final Sinks.Many<SeatMessage> seats = Sinks.many().unicast().onBackpressureBuffer();

		private final Sinks.Many<Long> signIns = Sinks.many().multicast().directBestEffort();

		private final Sinks.Empty<Void> closed = Sinks.empty();

		private final Sinks.Empty<Void> played = Sinks.empty();

		/** The engines announced and described on the first connection; kept, so that a reconnect starts no engine. */
		private volatile Described described;

		/** The connection the server's messages come from now, or null. */
		private Outbound outbound;

		/** The seats the server has assigned on the current connection; only their messages are sent. */
		private final Set<SeatKey> here = new HashSet<>();

		/** Per seat, the last {@code bestmove} sent on the current connection, so that a repeat is not sent twice. */
		private final Map<SeatKey, BestMove> sentHere = new HashMap<>();

		/** Per seat, the {@code bestmove} made while no connection held the seat, until it can be sent. */
		private final Map<SeatKey, BestMove> held = new HashMap<>();

		private long signedIn;

		private Table(ServersProperties.Server server, Mono<Void> drain) {
			this.drain = drain;
			this.seated = new Seated(server, playing, engine -> settings.footprint(engine).orElse(null));
		}

		/**
		 * Plays the seats until the table is closed: a close ends every engine process. When the drain completes,
		 * new assignments are refused and the games end once the running ones have.
		 */
		public Flux<Void> run() {
			Flux<Void> play = games.play(() -> described == null ? List.of() : described.announced(), seats.asFlux(),
					signIns.asFlux())
				.doOnNext(this::send)
				.doFinally(signal -> {
					played.tryEmitEmpty();
					playing.tryEmitNext(List.of());
				})
				.thenMany(Flux.empty());
			// Held seats end on a disconnect: their games continue later with fresh engines (F24).
			Flux<Void> draining = drain.doOnSuccess(done -> seated.drain()
				.forEach(seat -> games.release(seat.gameId(), seat.color(), "disconnected by the client's owner")))
				.then(seated.finished())
				.then(Mono.<Void>fromRunnable(() -> seated.complete(seats)))
				.flux();
			return Flux.merge(play, draining).takeUntilOther(closed.asMono());
		}

		/** Ends the table: its engines quit. */
		public void close() {
			closed.tryEmitEmpty();
		}

		/** The descriptions of the announced engines, read on the first connection only. */
		Mono<List<EngineDescription>> described() {
			return Mono.defer(() -> {
				Described known = described;
				if (known != null) {
					return Mono.just(known.descriptions());
				}
				List<String> announced = announced();
				return Flux.fromIterable(announced)
					.concatMap(games::describe)
					.collectList()
					.doOnNext(descriptions -> described = new Described(announced, descriptions));
			});
		}

		/** Completes once the games have ended, after a drain or a close. */
		Mono<Void> played() {
			return played.asMono();
		}

		boolean draining() {
			return seated.draining();
		}

		synchronized void attach(Outbound connection) {
			outbound = connection;
			here.clear();
			sentHere.clear();
		}

		synchronized void detach(Outbound connection) {
			if (outbound == connection) {
				outbound = null;
				here.clear();
				sentHere.clear();
			}
		}

		/** The server signed the client in again: a seat it does not assign again soon ends (F12). */
		void signedIn() {
			long count;
			synchronized (this) {
				count = ++signedIn;
			}
			signIns.tryEmitNext(count);
		}

		/**
		 * Hands a message of the server to the games, unless it assigns a game while the client drains.
		 *
		 * @return false when the assign is refused
		 */
		synchronized boolean admit(SeatMessage message, Outbound connection) {
			if (message instanceof Assign assign && outbound == connection && assign.gameId() != null
					&& assign.color() != null && !seated.draining()) {
				here.add(new SeatKey(assign.gameId(), assign.color()));
			}
			if (message instanceof End end && end.gameId() != null && end.color() != null) {
				SeatKey seat = new SeatKey(end.gameId(), end.color());
				held.remove(seat);
				sentHere.remove(seat);
			}
			boolean admitted = seated.admit(message, seats);
			// A game held while the client drains would never end: its seat is released, the game continues later
			// with a fresh engine (F24). The seat has taken the hold by now: the seats read synchronously.
			if (message instanceof Hold hold && seated.draining()) {
				games.release(hold.gameId(), hold.color(), "disconnected by the client's owner");
			}
			return admitted;
		}

		/**
		 * Sends a seat's message on the current connection if it holds the seat; a {@code bestmove} is kept until it
		 * does, and sent right after the seat's {@code ready}; other messages for a seat it does not hold are dropped:
		 * the server asks again.
		 */
		private synchronized void send(SeatMessage message) {
			seated.sent(message);
			SeatKey seat = message.gameId() == null || message.color() == null ? null
					: new SeatKey(message.gameId(), message.color());
			if (message instanceof End) {
				held.remove(seat);
				sentHere.remove(seat);
			}
			if (outbound != null && (seat == null || here.contains(seat))) {
				if (message instanceof BestMove bestMove) {
					if (bestMove.equals(sentHere.get(seat))) {
						return;
					}
					sentHere.put(seat, bestMove);
					held.remove(seat);
				}
				outbound.send(message);
				BestMove kept = message instanceof Ready ? held.remove(seat) : null;
				if (kept != null && !kept.equals(sentHere.get(seat))) {
					LOG.info("Game {}: sending the move {} made while the connection was lost", seat.gameId(), kept.move());
					sentHere.put(seat, kept);
					outbound.send(kept);
				}
			}
			else if (message instanceof BestMove bestMove) {
				LOG.info("Game {}: keeping the move {} until the server assigns the seat again", seat.gameId(),
						bestMove.move());
				held.put(seat, bestMove);
			}
		}
	}

	/** The engines of the first connection and their descriptions. */
	private record Described(List<String> announced, List<EngineDescription> descriptions) {
	}

	private record SeatKey(UUID gameId, Color color) {
	}

	/** The messages to the server; serialized, because pongs and games send from different threads. */
	private static final class Outbound {

		private final Sinks.Many<Message> sink = Sinks.many().unicast().onBackpressureBuffer();

		synchronized void send(Message message) {
			sink.tryEmitNext(message);
		}

		synchronized void complete() {
			sink.tryEmitComplete();
		}

		Flux<Message> messages() {
			return sink.asFlux();
		}
	}

	/** The connection the limits are checked and changed over (F44). */
	private record Live(String server, Outbound outbound, boolean changeable) {
	}

	/** What happens to the connection, for {@link Connections}. */
	public sealed interface Event {

		/**
		 * The server answered {@code hello}.
		 *
		 * @param account the name the client plays under, {@code username/client} (F05), or {@code null} from an
		 *        older server
		 */
		record SignedIn(String software, String protocol, String account) implements Event {
		}

		/** The server closed the connection, or it was closed. */
		record Closed(CloseStatus status) implements Event {
		}

		/** The server told of its scheduled update (F27). */
		record Notice(Maintenance message) implements Event {
		}
	}

	/**
	 * A game the client plays, as the web UI shows it.
	 *
	 * @param gameId the game
	 * @param color the colour of the client's engine
	 * @param engine the client's engine
	 * @param opponent the opponent as the server names it
	 * @param tournament the tournament, if any
	 * @param round its round
	 * @param timeControl the time control
	 * @param since when it was assigned
	 * @param moves the moves played, as of the last {@code go}
	 * @param whiteMs white's clock as of the last {@code go}
	 * @param blackMs black's clock as of the last {@code go}
	 * @param url the game's page on the server
	 * @param footprint what the engine's seat costs this client (F22), {@code null} when it is not measured
	 * @param auto whether the engine's entry joined the tournament by itself (F22)
	 * @param heldSince since when an admin's pause holds the game (F24), or {@code null}
	 */
	public record GameView(UUID gameId, Color color, String engine, String opponent, String tournament, String round,
			TimeControl timeControl, Instant since, int moves, Long whiteMs, Long blackMs, String url,
			Footprint footprint, boolean auto, Instant heldSince) {

		/** A game that is not held. */
		public GameView(UUID gameId, Color color, String engine, String opponent, String tournament, String round,
				TimeControl timeControl, Instant since, int moves, Long whiteMs, Long blackMs, String url,
				Footprint footprint, boolean auto) {
			this(gameId, color, engine, opponent, tournament, round, timeControl, since, moves, whiteMs, blackMs, url,
					footprint, auto, null);
		}
	}

	/**
	 * The seats the client holds on this connection, and the games the UI shows for them. Once it drains, it tells
	 * when the last game has ended.
	 */
	private static final class Seated {

		private final ServersProperties.Server server;

		private final Sinks.Many<List<GameView>> playing;

		private final Sinks.Empty<Void> finished = Sinks.empty();

		private final Map<String, GameView> games = new LinkedHashMap<>();

		private final Function<String, Footprint> footprints;

		private boolean draining;

		Seated(ServersProperties.Server server, Sinks.Many<List<GameView>> playing,
				Function<String, Footprint> footprints) {
			this.server = server;
			this.playing = playing;
			this.footprints = footprints;
		}

		/** Completes when no game is left after the drain. */
		Mono<Void> finished() {
			return finished.asMono();
		}

		/**
		 * From now on new assignments are refused; finished completes when no game is left.
		 *
		 * @return the games held by an admin's pause, which would otherwise never end (F24)
		 */
		synchronized List<GameView> drain() {
			draining = true;
			changed();
			return games.values().stream().filter(game -> game.heldSince() != null).toList();
		}

		synchronized boolean draining() {
			return draining;
		}

		/**
		 * Hands a message of the server to the games, unless it assigns a game while the client drains: checked and
		 * recorded in one step, so that no game is assigned after the last one was seen to end.
		 *
		 * @return false when the assign is refused
		 */
		synchronized boolean admit(SeatMessage message, Sinks.Many<SeatMessage> seats) {
			if (message instanceof Assign && draining) {
				return false;
			}
			// The games first: the end of the last game reaches its engine before the seats are completed.
			seats.tryEmitNext(message);
			received(message);
			return true;
		}

		/** No seat message follows once the last game has ended while draining. */
		synchronized void complete(Sinks.Many<SeatMessage> seats) {
			seats.tryEmitComplete();
		}

		private void received(SeatMessage message) {
			if (message.gameId() == null || message.color() == null) {
				return; // the games ignore it, and no end would take it off again
			}
			String seat = message.gameId() + "/" + message.color();
			switch (message) {
				// a seat assigned again after a lost connection keeps its view
				case Assign assign -> games.putIfAbsent(seat, new GameView(assign.gameId(), assign.color(), assign.engine(),
						assign.opponent(), assign.tournament(), assign.round(), assign.timeControl(), Instant.now(), 0,
						assign.timeControl() == null ? null : assign.timeControl().initialMs(),
						assign.timeControl() == null ? null : assign.timeControl().initialMs(), url(assign.gameId()),
						footprints.apply(assign.engine()), assign.joinedByItself()));
				case Go go -> games.computeIfPresent(seat, (key, game) -> new GameView(game.gameId(), game.color(),
						game.engine(), game.opponent(), game.tournament(), game.round(), game.timeControl(), game.since(),
						go.moves().size(), go.whiteMs(), go.blackMs(), game.url(), game.footprint(), game.auto()));
				// held by an admin's pause until the next go or end (F24); the first hold's time stays
				case Hold hold -> games.computeIfPresent(seat, (key, game) -> game.heldSince() != null ? game
						: new GameView(game.gameId(), game.color(), game.engine(), game.opponent(), game.tournament(),
								game.round(), game.timeControl(), game.since(), game.moves(), game.whiteMs(),
								game.blackMs(), game.url(), game.footprint(), game.auto(), Instant.now()));
				case End end -> games.remove(seat);
				default -> {
					return;
				}
			}
			changed();
		}

		synchronized void sent(SeatMessage message) {
			if (message instanceof End end) {
				games.remove(end.gameId() + "/" + end.color());
				changed();
			}
		}

		private void changed() {
			playing.tryEmitNext(List.copyOf(games.values()));
			if (draining && games.isEmpty()) {
				finished.tryEmitEmpty();
			}
		}

		/** The game page: the server's URL with http for ws, https for wss, and {@code /games/<id>}. */
		private String url(UUID gameId) {
			URI url = server.url();
			String scheme = "wss".equals(url.getScheme()) ? "https" : "http";
			return scheme + "://" + url.getRawAuthority() + "/games/" + gameId;
		}
	}

	/** Nothing came from the server for too long: the connection is dead, whatever the socket says. */
	static final class SilentServerException extends IllegalStateException {

		SilentServerException(Duration silence) {
			super("nothing came from the server for " + silence.toMillis() + " ms");
		}
	}

	/** The server speaks another major version of the protocol. */
	static final class IncompatibleServerException extends IllegalStateException {

		IncompatibleServerException(String message) {
			super(message);
		}
	}
}
