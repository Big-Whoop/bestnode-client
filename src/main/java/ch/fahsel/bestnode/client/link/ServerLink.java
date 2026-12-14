package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.ShownNames;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.BestMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hold;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Limits;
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
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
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
 * {@code hello}, the engines' descriptions with the client's limits (ADR 0019 of bestnode-server). It answers pings
 * at once. A {@code bestmove} made while no connection holds its seat is kept and sent once the server has assigned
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

	private final Sinks.Many<List<GameView>> playing = Sinks.many().replay().latest();

	public ServerLink(Settings settings, Games games, JsonMapper json) {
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
		return table.described().flatMap(descriptions -> connect(server, descriptions, table, events));
	}

	/** The games played now, whenever they change. */
	public Flux<List<GameView>> games() {
		return playing.asFlux();
	}

	private Mono<Void> connect(ServersProperties.Server server, List<EngineDescription> descriptions, Table table,
			Consumer<Event> events) {
		Limits limits = settings.limits();
		LOG.info("Connecting to {} with {} engines ({}), {} loaded and {} busy at most, {} cores", server.url(),
				descriptions.size(),
				logged(descriptions),
				limits.loaded(), limits.busy(), limits.cores());
		var http = HttpClient.create()
			.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) server.connectTimeout().toMillis());
		return new ReactorNettyWebSocketClient(http).execute(server.url(),
				session -> session(session, server, descriptions, limits, table, events));
	}

	private Mono<Void> session(WebSocketSession session, ServersProperties.Server server,
			List<EngineDescription> descriptions, Limits limits, Table table, Consumer<Event> events) {
		return Mono.defer(() -> {
			var outbound = new Outbound();
			// the engines as last sent on this connection, with their auto-join criteria at that moment (F21)
			var sent = new AtomicReference<List<EngineDescription>>();
			outbound.send(new Hello(Version.current(), SOFTWARE, server.name(), server.token()));
			table.attach(outbound);
			Mono<Void> sending = session.send(outbound.messages().map(message -> session.textMessage(encode(message))));
			Mono<Void> receiving = session.receive()
				.map(WebSocketMessage::getPayloadAsText)
				.doOnNext(text -> receive(text, server, descriptions, limits, outbound, table, events, sent))
				.then();
			// Auto-join criteria (F21) and display names (F23) changed in the web UI reach the server at once, in a new
			// engines message; every other change of the engines waits for the next connect (F10).
			Mono<Void> resending = settings.changes()
				.doOnNext(changed -> announce(descriptions, limits, outbound, sent, false, server))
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
					if (!table.draining()) {
						LOG.error("The server closed the connection: {} {}", status.getCode(), status.getReason());
					}
					events.accept(new Event.Closed(status));
				})
				.then();
			return Mono.firstWithSignal(receiving, drained, resending.then(Mono.never()))
				.then(closed)
				.doFinally(signal -> {
					table.detach(outbound);
					outbound.complete();
				})
				.and(sending);
		});
	}

	private void receive(String text, ServersProperties.Server server, List<EngineDescription> descriptions,
			Limits limits, Outbound outbound, Table table, Consumer<Event> events,
			AtomicReference<List<EngineDescription>> sent) {
		Message message;
		try {
			message = json.readValue(text, Message.class);
		}
		catch (JacksonException ex) {
			LOG.warn("Ignoring a message from the server that cannot be read: {}", ex.getOriginalMessage());
			return;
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
				announce(descriptions, limits, outbound, sent, true, server);
				table.signedIn();
			}
			case Ping ping -> outbound.send(new Pong(ping.nonce()));
			case SeatMessage seat -> {
				if (!table.admit(seat, outbound)) {
					LOG.info("Refusing game {}: the client is disconnecting", seat.gameId());
					outbound.send(new End(seat.gameId(), seat.color(), null, null, "the client is disconnecting"));
				}
			}
			default -> LOG.warn("Ignoring {} from the server", message.getClass().getSimpleName());
		}
	}

	/**
	 * The descriptions read on the first connection, each with its engine's auto-join criteria as configured now
	 * (F21): the criteria are settings, not something the engine reports, so they are never kept with the description.
	 */
	/**
	 * Sends the engines with their current auto-join criteria: always after the server's {@code hello}, otherwise only
	 * once signed in and when the criteria differ from those last sent. One at a time, so that a change made while the
	 * first {@code engines} is being built is not lost.
	 */
	private void announce(List<EngineDescription> descriptions, Limits limits, Outbound outbound,
			AtomicReference<List<EngineDescription>> sent, boolean first, ServersProperties.Server server) {
		synchronized (sent) {
			List<EngineDescription> now = withCriteria(descriptions);
			if (!first && (sent.get() == null || now.equals(sent.get()))) {
				return;
			}
			if (!first) {
				LOG.info("Sending the engines' auto-join criteria and names again to {}", server.url());
			}
			sent.set(now);
			outbound.send(new Engines(now, limits));
		}
	}

	private List<EngineDescription> withCriteria(List<EngineDescription> descriptions) {
		var current = settings.current();
		Map<String, ShownNames.Shown> shown = shownNames(descriptions);
		return descriptions.stream()
			.map(description -> new EngineDescription(description.name(), description.idName(), description.idAuthor(),
					description.options(), description.parallel(), description.threads(), description.hashMb(),
					current.engine(description.name()).map(EngineProperties.Engine::criteria).orElse(null),
					Optional.ofNullable(shown.get(description.name())).map(ShownNames.Shown::name).orElse(null)))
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
	 * The engines announced to the server: the first {@code bestnode.limits.announced} of the enabled engines, in
	 * configuration order, or all of them; at least one.
	 */
	private List<String> announced() {
		var current = settings.current();
		List<String> names = current.engines().stream()
			.filter(EngineProperties.Engine::enabled)
			.map(EngineProperties.Engine::name)
			.toList();
		if (names.isEmpty()) {
			throw new IllegalArgumentException("no engine is enabled; enable one to play for a server");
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
			this.seated = new Seated(server, playing);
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
	 * @param heldSince since when an admin's pause holds the game (F24), or {@code null}
	 */
	public record GameView(UUID gameId, Color color, String engine, String opponent, String tournament, String round,
			TimeControl timeControl, Instant since, int moves, Long whiteMs, Long blackMs, String url,
			Instant heldSince) {

		/** A game that is not held. */
		public GameView(UUID gameId, Color color, String engine, String opponent, String tournament, String round,
				TimeControl timeControl, Instant since, int moves, Long whiteMs, Long blackMs, String url) {
			this(gameId, color, engine, opponent, tournament, round, timeControl, since, moves, whiteMs, blackMs, url,
					null);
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

		private boolean draining;

		Seated(ServersProperties.Server server, Sinks.Many<List<GameView>> playing) {
			this.server = server;
			this.playing = playing;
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
						assign.timeControl() == null ? null : assign.timeControl().initialMs(), url(assign.gameId())));
				case Go go -> games.computeIfPresent(seat, (key, game) -> new GameView(game.gameId(), game.color(),
						game.engine(), game.opponent(), game.tournament(), game.round(), game.timeControl(), game.since(),
						go.moves().size(), go.whiteMs(), go.blackMs(), game.url()));
				// held by an admin's pause until the next go or end (F24); the first hold's time stays
				case Hold hold -> games.computeIfPresent(seat, (key, game) -> game.heldSince() != null ? game
						: new GameView(game.gameId(), game.color(), game.engine(), game.opponent(), game.tournament(),
								game.round(), game.timeControl(), game.since(), game.moves(), game.whiteMs(),
								game.blackMs(), game.url(), Instant.now()));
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

	/** The server speaks another major version of the protocol. */
	static final class IncompatibleServerException extends IllegalStateException {

		IncompatibleServerException(String message) {
			super(message);
		}
	}
}
