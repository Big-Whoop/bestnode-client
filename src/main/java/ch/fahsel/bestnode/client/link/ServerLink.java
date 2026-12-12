package ch.fahsel.bestnode.client.link;

import ch.fahsel.bestnode.client.ApplicationExit;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.play.Games;
import ch.fahsel.bestnode.client.selfplay.SelfPlayProperties;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Message;
import ch.fahsel.bestnode.protocol.Ping;
import ch.fahsel.bestnode.protocol.Pong;
import ch.fahsel.bestnode.protocol.ProtocolVersion;
import ch.fahsel.bestnode.protocol.SeatMessage;
import ch.fahsel.bestnode.protocol.Version;
import io.netty.channel.ChannelOption;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.http.client.HttpClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The connection to the server, when {@code bestnode.server.url} is set. On start it describes the engine
 * (handshake, options, quit), connects, sends {@code hello} and, after the server's {@code hello}, the engine's
 * description. It answers pings at once and hands the messages of the games to {@link Games}. When the
 * connection ends, every engine process is ended and the client exits with code 1; reconnects follow in F06.
 * The one place in networked play that subscribes.
 */
@Component
public class ServerLink implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(ServerLink.class);

	private static final String SOFTWARE = "bestnode-client " + version();

	private final ServerProperties server;

	private final Games games;

	private final JsonMapper json;

	private final ApplicationExit exit;

	private final String engine;

	private volatile Disposable running;

	private volatile boolean started;

	public ServerLink(ServerProperties server, EngineProperties engines, SelfPlayProperties selfPlay, Games games,
			JsonMapper json, ApplicationExit exit) {
		this.server = server;
		this.games = games;
		this.json = json;
		this.exit = exit;
		this.engine = server.url() == null ? null : engine(server, engines);
		if (server.url() != null && selfPlay.enabled()) {
			throw new IllegalStateException(
					"bestnode.selfplay.enabled and bestnode.server.url exclude each other: set only one");
		}
	}

	@Override
	public void start() {
		started = true;
		if (server.url() == null) {
			LOG.info("No server configured (bestnode.server.url)");
			return;
		}
		running = games.describe(engine).flatMap(this::connect).subscribe(done -> {
		}, error -> {
			LOG.error("Networked play failed: {}", error.getMessage(), error);
			exit.exit(1);
		}, () -> {
			LOG.error("The connection to {} ended", server.url());
			exit.exit(1);
		});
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

	private Mono<Void> connect(EngineDescription description) {
		LOG.info("Connecting to {} with {} ({})", server.url(), description.name(), description.idName());
		var http = HttpClient.create()
			.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) server.connectTimeout().toMillis());
		return new ReactorNettyWebSocketClient(http).execute(server.url(), session -> session(session, description));
	}

	private Mono<Void> session(WebSocketSession session, EngineDescription description) {
		return Mono.defer(() -> {
			var outbound = new Outbound();
			Sinks.Many<SeatMessage> seats = Sinks.many().unicast().onBackpressureBuffer();
			outbound.send(new Hello(Version.current(), SOFTWARE, server.name(), server.token()));
			Mono<Void> sending = session.send(outbound.messages().map(message -> session.textMessage(encode(message))));
			Mono<Void> receiving = session.receive()
				.map(WebSocketMessage::getPayloadAsText)
				.doOnNext(text -> receive(text, description, outbound, seats))
				.then();
			Mono<Void> playing = games.play(engine, seats.asFlux()).doOnNext(outbound::send).then(Mono.never());
			Mono<Void> closed = session.closeStatus()
				.doOnNext(status -> LOG.error("The server closed the connection: {} {}", status.getCode(),
						status.getReason()))
				.then();
			return Mono.firstWithSignal(receiving, playing)
				.then(closed)
				.doFinally(signal -> {
					seats.tryEmitComplete();
					outbound.complete();
				})
				.and(sending);
		});
	}

	private void receive(String text, EngineDescription description, Outbound outbound,
			Sinks.Many<SeatMessage> seats) {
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
				outbound.send(new Engines(List.of(description)));
			}
			case Ping ping -> outbound.send(new Pong(ping.nonce()));
			case SeatMessage seat -> seats.tryEmitNext(seat);
			default -> LOG.warn("Ignoring {} from the server", message.getClass().getSimpleName());
		}
	}

	private String encode(Message message) {
		return json.writeValueAsString(message);
	}

	private static String engine(ServerProperties server, EngineProperties engines) {
		if (server.engine() != null) {
			if (engines.engine(server.engine()).isEmpty()) {
				throw new IllegalArgumentException(
						"bestnode.server.engine " + server.engine() + " is not in bestnode.engines");
			}
			return server.engine();
		}
		if (engines.engines().size() != 1) {
			throw new IllegalArgumentException("bestnode.server.engine must name one of bestnode.engines, "
					+ "because a client plays with one engine and " + engines.engines().size() + " are configured");
		}
		return engines.engines().getFirst().name();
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

	/** The server speaks another major version of the protocol. */
	static final class IncompatibleServerException extends IllegalStateException {

		IncompatibleServerException(String message) {
			super(message);
		}
	}
}
