package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.client.engine.Engine;
import ch.fahsel.bestnode.client.engine.EngineException;
import ch.fahsel.bestnode.client.engine.EngineExitedException;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.Fen;
import ch.fahsel.bestnode.client.engine.UciCommands;
import ch.fahsel.bestnode.client.engine.UciMove;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.BestMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.SeatMessage;
import ch.fahsel.bestnode.protocol.Stop;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Plays the seats the server assigns: a new engine process per seat, {@code ready} after its handshake,
 * {@code position} and {@code go} from the typed fields of {@code go}, throttled {@code info}, {@code bestmove}
 * with the time the engine took, and {@code quit} after {@code end}. A seat whose engine fails answers
 * {@code end}. Cancelling ends every engine process.
 */
@Component
public class Games {

	private static final Logger LOG = LoggerFactory.getLogger(Games.class);

	/** Added to the side's time and the grace before the client gives up waiting for {@code bestmove}. */
	private static final Duration PATIENCE = Duration.ofSeconds(5);

	private final EngineLauncher launcher;

	private final EngineProperties engines;

	private final PlayProperties properties;

	public Games(EngineLauncher launcher, EngineProperties engines, PlayProperties properties) {
		this.launcher = launcher;
		this.engines = engines;
		this.properties = properties;
	}

	/**
	 * Starts the engine once, runs its handshake with its configured options, reads what it reports and quits
	 * it. Fails with an {@link EngineException} when it cannot be started or rejects its options.
	 */
	public Mono<EngineDescription> describe(String engineName) {
		return Mono.defer(() -> {
			Engine engine = launcher.launch(engineName);
			Mono<EngineDescription> description = engine.start(options(engineName))
				.map(info -> Descriptions.of(engineName, info))
				.flatMap(described -> quit(engine).thenReturn(described));
			return Flux.merge(engine.run().then(Mono.<EngineDescription>empty()), description).next();
		});
	}

	/** Plays every seat the server's messages assign, and emits the messages for the server. */
	public Flux<SeatMessage> play(String engineName, Flux<SeatMessage> fromServer) {
		return fromServer.groupBy(message -> new Seat(message.gameId(), message.color()))
			.flatMap(seat -> seat.switchOnFirst((first, messages) -> {
				if (first.get() instanceof Assign assign) {
					if (assign.gameId() == null || assign.color() == null) {
						LOG.warn("Ignoring an assign without game or colour: {}", assign);
						return Flux.<SeatMessage>empty();
					}
					if (assign.timeControl() == null) {
						return Flux.just(end(assign, "the assign has no time control"));
					}
					return seat(engineName, assign, messages.skip(1));
				}
				// e.g. the server's end for a seat this client already ended
				LOG.debug("Ignoring {} for a seat that is not assigned", first.get());
				return Flux.<SeatMessage>empty();
			}), Integer.MAX_VALUE);
	}

	private Flux<SeatMessage> seat(String engineName, Assign assign, Flux<SeatMessage> messages) {
		if (!engineName.equals(assign.engine())) {
			return Flux.just(end(assign, "this client plays " + engineName + ", not " + assign.engine()));
		}
		Fen start;
		try {
			start = new Fen(String.valueOf(assign.startFen()));
		}
		catch (IllegalArgumentException ex) {
			return Flux.just(end(assign, "the start position is not a FEN"));
		}
		LOG.info("Game {}: {} plays {} against {}", assign.gameId(), engineName, assign.color().name().toLowerCase(),
				assign.opponent());
		return Flux.defer(() -> {
			Engine engine = launcher.launch(engineName);
			AtomicBoolean ended = new AtomicBoolean();
			AtomicLong searches = new AtomicLong();
			Sinks.Many<Long> stopped = Sinks.many().replay().latest();
			Sinks.Empty<Void> done = Sinks.empty();
			Flux<SeatMessage> conversation = engine.start(options(engineName))
				.then(engine.newGame())
				.thenMany(Flux.concat(Mono.just(new Ready(assign.gameId(), assign.color())),
						messages.map(message -> {
							switch (message) {
								case End end -> {
									// an end while the engine thinks stops the search, so that quit follows at once
									ended.set(true);
									stopped.tryEmitNext(searches.get());
								}
								case Go go -> searches.incrementAndGet();
								case Stop stop -> stopped.tryEmitNext(searches.get());
								default -> {
								}
							}
							return new Received(message, searches.get());
						})
							.takeUntil(received -> received.message() instanceof End)
							// The server's messages are read as they arrive, while a search runs: a stop must not
							// wait for the search it stops.
							.onBackpressureBuffer()
							.concatMap(received -> handle(engine, assign, start, received.message(),
									stopped.asFlux().filter(search -> search == received.search())))))
				.onErrorResume(error -> Flux.just(end(assign, failure(engine, error))))
				.doFinally(signal -> done.tryEmitEmpty());
			Mono<SeatMessage> exited = engine.run()
				.then(Mono.defer(() -> ended.get() ? Mono.<SeatMessage>empty()
						: Mono.just(end(assign, engine.name() + " exited during the game"))))
				.takeUntilOther(done.asMono());
			return Flux.merge(conversation, exited).takeUntil(End.class::isInstance);
		});
	}

	private Flux<SeatMessage> handle(Engine engine, Assign assign, Fen start, SeatMessage message,
			Flux<Long> stops) {
		return switch (message) {
			case Go go -> go(engine, assign, start, go, stops);
			case End end -> {
				LOG.info("Game {}: {} ({}, {})", assign.gameId(), end.result() == null ? "not counted" : end.result().pgn(),
						end.termination() == null ? "" : end.termination().pgn(), end.reason());
				yield quit(engine).thenMany(Flux.empty());
			}
			case Stop stop -> Flux.empty();
			default -> {
				LOG.warn("Game {}: ignoring {}", assign.gameId(), message);
				yield Flux.empty();
			}
		};
	}

	private Flux<SeatMessage> go(Engine engine, Assign assign, Fen start, Go go, Flux<Long> stops) {
		List<UciMove> moves = new ArrayList<>();
		for (String move : go.moves()) {
			Optional<UciMove> parsed = move == null ? Optional.empty() : UciMove.parse(move);
			if (parsed.isEmpty()) {
				return Flux.just(end(assign, "the server sent a move that is not UCI notation"));
			}
			moves.add(parsed.get());
		}
		String position = UciCommands.position(start, moves);
		String goLine = UciCommands.go(Duration.ofMillis(go.whiteMs()), Duration.ofMillis(go.blackMs()),
				Duration.ofMillis(go.whiteIncrementMs()), Duration.ofMillis(go.blackIncrementMs()));
		long remaining = assign.color() == Color.WHITE ? go.whiteMs() : go.blackMs();
		Duration limit = Duration.ofMillis(Math.max(0, remaining)).plus(engines.uci().bestmoveGrace()).plus(PATIENCE);
		return Flux.defer(() -> {
			AtomicBoolean halted = new AtomicBoolean();
			Sinks.Empty<Void> halting = Sinks.empty();
			// Subscribed first: it writes position and go, so a stop always follows the go it stops. After a stop
			// the engine has quit-timeout to answer; its late bestmove must not answer the next go.
			Mono<Engine.BestMove> answer = engine.go(position, goLine, limit)
				.timeout(halting.asMono().then(Mono.delay(engines.uci().quitTimeout())))
				.cache();
			Mono<SeatMessage> best = answer.filter(move -> !halted.get())
				.<SeatMessage>map(move -> UciMove.parse(move.move()).isPresent()
						? new BestMove(assign.gameId(), assign.color(), move.move(), move.took().toMillis())
						: end(assign, engine.name() + " answered bestmove '" + printable(move.move())
								+ "', which is not UCI notation"))
				.onErrorResume(TimeoutException.class, timeout -> halted.get()
						? Mono.just(end(assign, engine.name() + " did not answer bestmove after stop"))
						: Mono.error(timeout));
			Flux<SeatMessage> infos = engine.lines()
				.filter(line -> line.startsWith("info "))
				.mapNotNull(line -> InfoParser.parse(line, assign.gameId(), assign.color(), moves.size()).orElse(null))
				.sample(properties.infoInterval())
				.filter(info -> !halted.get())
				.cast(SeatMessage.class)
				.takeUntilOther(answer.onErrorComplete());
			// A stopped search still ends with its bestmove, which is dropped.
			Mono<SeatMessage> halt = stops.next().doOnNext(stop -> {
				halted.set(true);
				LOG.info("Game {}: the search was stopped", assign.gameId());
				engine.stop();
				halting.tryEmitEmpty();
			}).takeUntilOther(answer.onErrorComplete()).then(Mono.empty());
			return Flux.merge(best, infos, halt);
		});
	}

	private Mono<Void> quit(Engine engine) {
		Duration timeout = engines.uci().quitTimeout();
		return Mono.fromRunnable(engine::quit)
			.then(engine.exited()
				.timeout(timeout, Mono.fromRunnable(
						() -> LOG.warn("{} did not exit within {} after quit, ending it", engine.name(), timeout))));
	}

	private Map<String, String> options(String engineName) {
		return engines.engine(engineName).map(EngineProperties.Engine::options).orElse(Map.of());
	}

	private static String failure(Engine engine, Throwable error) {
		return switch (error) {
			case EngineExitedException exited -> engine.name() + " exited during the game";
			case TimeoutException timeout -> engine.name() + " did not answer bestmove in time";
			case EngineException failed -> failed.getMessage();
			default -> engine.name() + " failed: " + error.getClass().getSimpleName();
		};
	}

	private static End end(Assign assign, String reason) {
		LOG.warn("Game {}: ending the seat, {}", assign.gameId(), reason);
		return new End(assign.gameId(), assign.color(), null, null, reason);
	}

	private static String printable(String text) {
		String clean = text.replaceAll("\\p{Cntrl}", " ");
		return clean.length() > 20 ? clean.substring(0, 20) + "..." : clean;
	}

	private record Seat(UUID gameId, Color color) {
	}

	/** A message from the server with the number of the search it belongs to, counted as it arrives. */
	private record Received(SeatMessage message, long search) {
	}
}
