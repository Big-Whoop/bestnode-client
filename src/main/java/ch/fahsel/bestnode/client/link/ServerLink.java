package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.client.settings.ServersProperties;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.Message;
import ch.fahsel.bestnode.protocol.Ping;
import ch.fahsel.bestnode.protocol.Pong;
import ch.fahsel.bestnode.protocol.ProtocolVersion;
import ch.fahsel.bestnode.protocol.SeatMessage;
import ch.fahsel.bestnode.protocol.TimeControl;
import ch.fahsel.bestnode.protocol.Version;
import io.netty.channel.ChannelOption;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * One connection to a server, for as long as it is subscribed: it describes the announced engines one after the
 * other (handshake, options, quit), connects, sends {@code hello} and, after the server's {@code hello}, the
 * engines' descriptions with the client's limits (ADR 0019 of bestnode-server). It answers pings at once and hands
 * the messages of the games to {@link Games}. Cancelling it ends every engine process. {@link Connections} decides
 * when to connect (F10).
 */
@Component
public class ServerLink {

	private static final Logger LOG = LoggerFactory.getLogger(ServerLink.class);

	private static final String SOFTWARE = "bestnode-client " + version();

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
	 * Connects and plays until the connection ends. When {@code drain} completes, new assignments are answered
	 * with {@code end} and the connection is closed once the running games have ended.
	 *
	 * @param events told when the server signed the client in and when it closed the connection
	 */
	public Mono<Void> connect(ServersProperties.Server server, Mono<Void> drain, Consumer<Event> events) {
		return Mono.defer(() -> {
			List<String> announced = announced();
			return Flux.fromIterable(announced)
				.concatMap(games::describe)
				.collectList()
				.flatMap(descriptions -> connect(server, announced, descriptions, drain, events));
		}).doFinally(signal -> playing.tryEmitNext(List.of()));
	}

	/** The games played now, whenever they change. */
	public Flux<List<GameView>> games() {
		return playing.asFlux();
	}

	private Mono<Void> connect(ServersProperties.Server server, List<String> announced,
			List<EngineDescription> descriptions, Mono<Void> drain, Consumer<Event> events) {
		LimitsProperties limits = settings.current().limits();
		LOG.info("Connecting to {} with {} engines ({}), {} loaded and {} busy at most", server.url(), descriptions.size(),
				descriptions.stream().map(description -> description.name() + " (" + description.idName() + ")")
					.collect(Collectors.joining(", ")),
				limits.loaded(), limits.busy());
		var http = HttpClient.create()
			.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) server.connectTimeout().toMillis());
		return new ReactorNettyWebSocketClient(http).execute(server.url(),
				session -> session(session, server, announced, descriptions, limits.limits(), drain, events));
	}

	private Mono<Void> session(WebSocketSession session, ServersProperties.Server server, List<String> announced,
			List<EngineDescription> descriptions, Limits limits, Mono<Void> drain, Consumer<Event> events) {
		return Mono.defer(() -> {
			var outbound = new Outbound();
			Sinks.Empty<Void> finished = Sinks.empty();
			var seated = new Seated(server, playing, finished);
			Sinks.Many<SeatMessage> seats = Sinks.many().unicast().onBackpressureBuffer();
			outbound.send(new Hello(Version.current(), SOFTWARE, server.name(), server.token()));
			Mono<Void> sending = session.send(outbound.messages().map(message -> session.textMessage(encode(message))));
			Mono<Void> receiving = session.receive()
				.map(WebSocketMessage::getPayloadAsText)
				.doOnNext(text -> receive(text, server, descriptions, limits, outbound, seats, seated, events))
				.then();
			Sinks.Empty<Void> played = Sinks.empty();
			Mono<Void> play = games.play(announced, seats.asFlux()).doOnNext(message -> {
				seated.sent(message);
				outbound.send(message);
			}).doOnComplete(played::tryEmitEmpty).then(Mono.never());
			// Once the last game has ended no seat message is expected any more: the seats are completed, and the
			// connection is closed only when every engine has quit, so that none is ended by the close.
			Mono<Void> drained = drain.doOnSuccess(done -> seated.drain())
				.then(finished.asMono())
				.then(Mono.defer(() -> {
					seated.complete(seats);
					return played.asMono();
				}))
				.then(Mono.defer(() -> {
					LOG.info("The running games have ended; disconnecting from {}", server.url());
					return session.close(CloseStatus.NORMAL);
				}));
			Mono<Void> closed = session.closeStatus()
				.doOnNext(status -> {
					if (!seated.draining()) {
						LOG.error("The server closed the connection: {} {}", status.getCode(), status.getReason());
					}
					events.accept(new Event.Closed(status));
				})
				.then();
			return Mono.firstWithSignal(receiving, play, drained)
				.then(closed)
				.doFinally(signal -> {
					seats.tryEmitComplete();
					outbound.complete();
				})
				.and(sending);
		});
	}

	private void receive(String text, ServersProperties.Server server, List<EngineDescription> descriptions,
			Limits limits, Outbound outbound, Sinks.Many<SeatMessage> seats, Seated seated, Consumer<Event> events) {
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
						hello.protocol().major() + "." + hello.protocol().minor()));
				outbound.send(new Engines(descriptions, limits));
			}
			case Ping ping -> outbound.send(new Pong(ping.nonce()));
			case SeatMessage seat -> {
				if (!seated.admit(seat, seats)) {
					LOG.info("Refusing game {}: the client is disconnecting", seat.gameId());
					outbound.send(new End(seat.gameId(), seat.color(), null, null, "the client is disconnecting"));
				}
			}
			default -> LOG.warn("Ignoring {} from the server", message.getClass().getSimpleName());
		}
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

		/** The server answered {@code hello}. */
		record SignedIn(String software, String protocol) implements Event {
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
	 */
	public record GameView(UUID gameId, Color color, String engine, String opponent, String tournament, String round,
			TimeControl timeControl, Instant since, int moves, Long whiteMs, Long blackMs, String url) {
	}

	/**
	 * The seats the client holds on this connection, and the games the UI shows for them. Once it drains, it tells
	 * when the last game has ended.
	 */
	private static final class Seated {

		private final ServersProperties.Server server;

		private final Sinks.Many<List<GameView>> playing;

		private final Sinks.Empty<Void> finished;

		private final Map<String, GameView> games = new LinkedHashMap<>();

		private boolean draining;

		Seated(ServersProperties.Server server, Sinks.Many<List<GameView>> playing, Sinks.Empty<Void> finished) {
			this.server = server;
			this.playing = playing;
			this.finished = finished;
		}

		/** From now on new assignments are refused; finished completes when no game is left. */
		synchronized void drain() {
			draining = true;
			changed();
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
			received(message);
			seats.tryEmitNext(message);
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
				case Assign assign -> games.put(seat, new GameView(assign.gameId(), assign.color(), assign.engine(),
						assign.opponent(), assign.tournament(), assign.round(), assign.timeControl(), Instant.now(), 0,
						assign.timeControl() == null ? null : assign.timeControl().initialMs(),
						assign.timeControl() == null ? null : assign.timeControl().initialMs(), url(assign.gameId())));
				case Go go -> games.computeIfPresent(seat, (key, game) -> new GameView(game.gameId(), game.color(),
						game.engine(), game.opponent(), game.tournament(), game.round(), game.timeControl(), game.since(),
						go.moves().size(), go.whiteMs(), go.blackMs(), game.url()));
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
