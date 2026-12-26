package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.client.engine.Engine;
import ch.fahsel.bestnode.client.engine.EngineCatalog;
import ch.fahsel.bestnode.client.engine.EngineException;
import ch.fahsel.bestnode.client.engine.EngineExitedException;
import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.Fen;
import ch.fahsel.bestnode.client.engine.UciCommands;
import ch.fahsel.bestnode.client.engine.UciMove;
import ch.fahsel.bestnode.client.engine.UciOption;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.BestMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hold;
import ch.fahsel.bestnode.protocol.Info;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.SeatMessage;
import ch.fahsel.bestnode.protocol.Stop;
import ch.fahsel.bestnode.protocol.Variant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.GroupedFlux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Plays the seats the server assigns to its announced engines within the client's limits (a seat beyond them is
 * answered with {@code end}): a new engine process per seat, {@code ready} after its handshake,
 * {@code position} and {@code go} from the typed fields of {@code go}, {@code info} throttled per line, {@code bestmove}
 * with the time the engine took, and {@code quit} after {@code end}. {@code MultiPV}, {@code Ponder} and
 * {@code UCI_Chess960} are set from the assign when the engine has them; with pondering, the engine thinks on the opponent's time after a
 * {@code bestmove} with a ponder move. A seat whose engine fails answers {@code end}. Cancelling ends every engine
 * process.
 *
 * <p>A seat outlives a lost connection (F12): its engine goes on searching or pondering. When the server assigns the
 * seat again after a sign-in, the seat answers {@code ready} at once with the running engine; a {@code go} for a
 * position it has already answered is answered with the same {@code bestmove} again, and a seat that is not assigned
 * again within {@code bestnode.reassign-timeout} (30 s) after a sign-in ends.
 *
 * <p>A seat told to {@code hold} by an admin's pause (F24) stops pondering and keeps its engine until the next
 * {@code go} or {@code end}, across lost connections and server restarts, also those of an update (F53); after a
 * sign-in it waits {@code bestnode.held-reassign-timeout} (5 min) for its assign. Its owner can release it, which ends
 * the seat.
 */
@Component
public class Games {

	private static final Logger LOG = LoggerFactory.getLogger(Games.class);

	/** Added to the side's time and the grace before the client gives up waiting for {@code bestmove}. */
	private static final Duration PATIENCE = Duration.ofSeconds(5);

	/** The most lines a tournament may ask for. */
	static final int MAX_MULTI_PV = 8;

	/** How long a footprint measurement searches (F22). */
	static final Duration MEASURE_SEARCH = Duration.ofSeconds(3);

	/** How long it waits for {@code bestmove} before the measurement fails. */
	private static final Duration MEASURE_LIMIT = Duration.ofSeconds(10);

	/** The memory added to the configured {@code Hash} where the peak cannot be read. */
	private static final long ESTIMATED_OVERHEAD_MB = 64;

	/** The usual default of {@code Hash} where neither the configuration nor the engine tells it. */
	private static final long DEFAULT_HASH_MB = 16;

	private final EngineLauncher launcher;

	private final EngineCatalog catalog;

	private final PlayProperties properties;

	private final Machine machine;

	/** The seats held by an admin's pause (F24), with what releases each; for the web UI. */
	private final Map<Seat, Sinks.One<String>> held = new ConcurrentHashMap<>();

	/** Whether any seat is held, whenever that may have changed (F53). */
	private final Sinks.Many<Boolean> holding = Sinks.many().replay().latestOrDefault(false);

	/** The UCI {@code id name} each engine reported when it was read last, by key (F23); kept in memory only. */
	private final Map<String, String> idNames = new ConcurrentHashMap<>();

	private final MachineLimits limits;

	private final LocalMachine local;

	public Games(EngineLauncher launcher, EngineCatalog catalog, MachineLimits limits, PlayProperties properties,
			LocalMachine local) {
		this.launcher = launcher;
		this.catalog = catalog;
		this.properties = properties;
		this.limits = limits;
		this.local = local;
		this.machine = new Machine(limits);
	}

	/**
	 * Starts the engine once, runs its handshake with its configured options, reads what it reports and quits
	 * it. Fails with an {@link EngineException} when it cannot be started or rejects its options.
	 */
	public Mono<EngineDescription> describe(String engineName) {
		return read(engineName, true).map(info -> Descriptions.of(engineName, info,
				catalog.engines().engine(engineName).orElse(null), limits.footprint(engineName).orElse(null)));
	}

	/**
	 * Starts the engine once, runs its handshake without setting any option, reads what it reports, with the
	 * defaults of its options, and quits it; for the web UI's options form (F10).
	 */
	public Mono<EngineInfo> inspect(String engineName) {
		return read(engineName, false);
	}

	/** The UCI {@code id name} the engine reported when it was read last since the client started (F23). */
	public Optional<String> idName(String engineName) {
		return Optional.ofNullable(idNames.get(engineName));
	}

	/** Forgets the engine's UCI name, when it was removed or its executable changed (F23). */
	public void forget(String engineName) {
		idNames.remove(engineName);
	}

	/** How many games the engine plays now (F20). */
	public int games(String engineName) {
		return machine.games(engineName);
	}

	/** Whether the seat is held by an admin's pause (F24). */
	public boolean held(UUID gameId, Color color) {
		return held.containsKey(new Seat(gameId, color));
	}

	/** Whether any seat is held by a pause, now and whenever that changes (F53). */
	public Flux<Boolean> holding() {
		return holding.asFlux().distinctUntilChanged();
	}

	private synchronized void heldChanged() {
		holding.tryEmitNext(!held.isEmpty());
	}

	/**
	 * Ends a seat held by an admin's pause (F24): its engine quits and the server gets {@code end}, which for a held
	 * game is no failure; the game continues later with a fresh engine.
	 *
	 * @return false when the seat is not held
	 */
	public boolean release(UUID gameId, Color color, String reason) {
		Sinks.One<String> release = held.get(new Seat(gameId, color));
		return release != null && release.tryEmitValue(reason).isSuccess();
	}

	/** What the running games use now, against the limits (F22). */
	public Load load() {
		return machine.load();
	}

	/** Reads an engine: starts it, runs its handshake, reads what it reports and quits it. */
	private Mono<EngineInfo> read(String engineName, boolean configured) {
		return Mono.defer(() -> {
			Engine engine = launcher.launch(engineName);
			// An engine that exits is reported once, below: run() ends first, and a question that learns of the
			// exit later must not fail a second time.
			Mono<EngineInfo> info = engine.start(configured ? options(engineName) : Map.of())
				.flatMap(read -> quit(engine).thenReturn(read))
				.onErrorResume(EngineExitedException.class, exited -> Mono.empty());
			return Flux.merge(engine.run().then(Mono.<EngineInfo>empty()), info)
				.next()
				.switchIfEmpty(Mono.error(() -> new EngineExitedException(engineName)));
		})
			.onErrorMap(error -> !(error instanceof EngineException),
					error -> new EngineException(engineName + " cannot be started: " + error.getMessage(), error))
			.doOnNext(info -> {
				if (info.name() != null) {
					idNames.put(engineName, info.name());
				}
			});
	}

	/**
	 * Measures what one process of the engine uses (F22): started with its configured options, MultiPV 1 and
	 * pondering off, {@code go movetime 3000} from the start position, then {@code quit}. Threads are the larger of its
	 * {@code Threads} (1 without the option) and the CPU time of the search over its wall time, rounded up (only for a
	 * search of at least a second, a shorter one tells nothing); memory its
	 * peak resident memory plus 10 %, rounded up to 10 MB, or its {@code Hash} plus 64 MB, estimated, where the peak
	 * cannot be read. Fails with an {@link EngineException} when the engine cannot start, exits or does not answer
	 * {@code bestmove} within 10 s.
	 */
	public Mono<Measured> measure(String engineName) {
		return Mono.defer(() -> {
			Engine engine = launcher.launch(engineName);
			Mono<Measured> measured = engine.start(info -> measuring(engineName, info))
				.doOnNext(info -> {
					if (info.name() != null) {
						idNames.put(engineName, info.name());
					}
				})
				.flatMap(info -> engine.newGame()
					.then(engine.pid())
					.flatMap(pid -> local.usage(pid).flatMap(before -> {
						long started = System.nanoTime();
						return engine
							.go("position startpos", "go movetime " + MEASURE_SEARCH.toMillis(), MEASURE_LIMIT)
							.then(local.usage(pid))
							.map(after -> Measured.of(info, catalog.engines().engine(engineName).orElse(null), before,
									after, Duration.ofNanos(System.nanoTime() - started)));
					})))
				.flatMap(result -> quit(engine).thenReturn(result))
				.onErrorMap(TimeoutException.class,
						timeout -> new EngineException(engineName + " did not answer bestmove within "
								+ MEASURE_LIMIT.toSeconds() + " s"))
				.onErrorResume(EngineExitedException.class, exited -> Mono.empty());
			return Flux.merge(engine.run().then(Mono.<Measured>empty()), measured)
				.next()
				// with its exit code, which tells an illegal instruction (F25)
				.switchIfEmpty(engine.exitCode()
					.map(Optional::of)
					.defaultIfEmpty(Optional.empty())
					.flatMap(code -> Mono.error(new EngineExitedException(
							engineName + " exited during the measurement", code.orElse(null)))));
		})
			.onErrorMap(error -> !(error instanceof EngineException),
					error -> new EngineException(engineName + " cannot be measured: " + error.getMessage(), error));
	}

	/** The configured options with MultiPV 1 and pondering off, where the engine has them. */
	private Map<String, String> measuring(String engineName, EngineInfo info) {
		Map<String, String> options = new LinkedHashMap<>(options(engineName));
		setting(info, options, "MultiPV", "1");
		setting(info, options, "Ponder", "false");
		return options;
	}

	/**
	 * What one process of an engine used.
	 *
	 * @param threads the threads it searched with
	 * @param memoryMb its memory, in MB
	 * @param estimated whether the memory is estimated from {@code Hash}
	 */
	public record Measured(int threads, long memoryMb, boolean estimated) {

		/** The share added to the measured peak. */
		private static final double MARGIN = 1.1;

		/** The step the memory is rounded up to, in MB. */
		private static final long STEP_MB = 10;

		/** How far above a whole thread the CPU time may go before it counts as one more (timer and I/O noise). */
		private static final double NOISE = 0.05;

		/**
		 * The shortest search whose CPU time tells the threads: an engine that answers sooner, ignoring
		 * {@code movetime}, spent its time mostly starting up.
		 */
		private static final Duration TELLING = Duration.ofSeconds(1);

		static Measured of(EngineInfo info, EngineProperties.Engine configured, LocalMachine.ProcessUsage before,
				LocalMachine.ProcessUsage after, Duration wall) {
			long configuredThreads = Descriptions.value(info, configured, "Threads") == null ? 1
					: Descriptions.value(info, configured, "Threads");
			int threads = (int) Math.max(1, configuredThreads);
			if (before.cpu() != null && after.cpu() != null && wall.compareTo(TELLING) >= 0) {
				double used = (double) after.cpu().minus(before.cpu()).toNanos() / wall.toNanos();
				threads = (int) Math.max(threads, Math.ceil(used - NOISE));
			}
			if (after.peakKb() != null) {
				long mb = (long) Math.ceil(after.peakKb() / 1024.0 * MARGIN);
				return new Measured(threads, roundUp(mb), false);
			}
			Long hash = Descriptions.value(info, configured, "Hash");
			return new Measured(threads, roundUp((hash == null ? DEFAULT_HASH_MB : hash) + ESTIMATED_OVERHEAD_MB), true);
		}

		private static long roundUp(long mb) {
			return Math.max(STEP_MB, (mb + STEP_MB - 1) / STEP_MB * STEP_MB);
		}
	}

	/**
	 * Plays every seat the server's messages assign to one of the announced engines, within the client's limits,
	 * and emits the messages for the server.
	 */
	public Flux<SeatMessage> play(List<String> engineNames, Flux<SeatMessage> fromServer) {
		return play(() -> engineNames, fromServer, Flux.never());
	}

	/**
	 * Plays every seat the server's messages assign to one of the announced engines, within the client's limits,
	 * across connections (F12), and emits the messages for the server.
	 *
	 * @param engineNames the engines announced when an assign arrives
	 * @param signIns a signal each time the client is signed in again; each seat then waits for its assign again
	 */
	public Flux<SeatMessage> play(Supplier<List<String>> engineNames, Flux<SeatMessage> fromServer, Flux<?> signIns) {
		return Flux.defer(() -> {
			// A seat is given back with its game's end, so that the server's next assign finds it free even while
			// the old engine is still quitting.
			return fromServer.doOnNext(message -> {
				if (message instanceof End end && end.gameId() != null && end.color() != null) {
					machine.release(end.gameId(), end.color());
				}
			})
				.transform(Games::bySeat)
				.flatMap(seat -> seat.switchOnFirst((first, messages) -> {
					if (first.get() instanceof Assign assign) {
						if (assign.gameId() == null || assign.color() == null) {
							LOG.warn("Ignoring an assign without game or colour: {}", assign);
							return Flux.<SeatMessage>empty();
						}
						if (assign.timeControl() == null) {
							return Flux.just(end(assign, "the assign has no time control"));
						}
						if (!engineNames.get().contains(assign.engine())) {
							return Flux.just(end(assign, "this client does not announce " + assign.engine()));
						}
						Optional<Footprint> footprint = limits.footprint(assign.engine());
						if (footprint.isEmpty()) {
							return Flux.just(end(assign, assign.engine() + " is not measured for its configuration"));
						}
						String over = machine.take(assign.gameId(), assign.color(), assign.pondering(), assign.engine(),
								footprint.get(), assign.joinedByItself());
						if (over != null) {
							LOG.warn("Game {}: refusing {} for {}: {}", assign.gameId(), assign.color().name().toLowerCase(),
									assign.engine(), over);
							return Flux.just(end(assign, over));
						}
						// the seat is free before its end reaches the server, which may assign the next one at once
						return seat(assign.engine(), assign, messages.skip(1), signIns)
							.doOnNext(message -> {
								if (message instanceof End) {
									machine.release(assign.gameId(), assign.color());
								}
							})
							.doFinally(signal -> machine.release(assign.gameId(), assign.color()));
					}
					// e.g. the server's end for a seat this client already ended
					LOG.debug("Ignoring {} for a seat that is not assigned", first.get());
					return Flux.<SeatMessage>empty();
				}), Integer.MAX_VALUE);
		});
	}

	/**
	 * The server's messages, one group per seat. Without a bound on what is requested: each seat ends by cancelling
	 * its group, and with several seats at once Reactor's {@code groupBy} loses part of its prefetch with each such
	 * cancel; with the default prefetch of 256 it stopped requesting after a few hundred games, and the client then
	 * read no message of the server any more, silently (2026-12-14). The messages are buffered before anyway.
	 */
	static <M extends SeatMessage> Flux<GroupedFlux<Seat, M>> bySeat(Flux<M> messages) {
		return messages.groupBy(message -> new Seat(message.gameId(), message.color()), Integer.MAX_VALUE);
	}

	private Flux<SeatMessage> seat(String engineName, Assign assign, Flux<SeatMessage> messages, Flux<?> signIns) {
		if (assign.lines() < 1 || assign.lines() > MAX_MULTI_PV) {
			return Flux.just(end(assign, "the assign asks for " + assign.lines() + " lines, 1 to " + MAX_MULTI_PV
					+ " are possible"));
		}
		Fen start;
		try {
			start = new Fen(String.valueOf(assign.startFen()), assign.rules() == Variant.CHESS960);
		}
		catch (IllegalArgumentException ex) {
			return Flux.just(end(assign, "the start position is not a FEN"));
		}
		LOG.info("Game {}{}: {} plays {} against {}{}", assign.gameId(),
				assign.tournament() == null ? "" : " (" + assign.tournament() + ", round " + assign.round() + ")",
				engineName, assign.color().name().toLowerCase(), assign.opponent(),
				assign.pondering() ? ", pondering" : "");
		return Flux.defer(() -> {
			Engine engine = launcher.launch(engineName);
			Seating seating = new Seating(engine, assign, start);
			AtomicBoolean ended = new AtomicBoolean();
			AtomicLong searches = new AtomicLong();
			AtomicLong arrivals = new AtomicLong();
			Sinks.Many<Long> stopped = Sinks.many().replay().latest();
			Sinks.Many<Long> arrived = Sinks.many().replay().latest();
			Sinks.Empty<Void> done = Sinks.empty();
			// The server assigned the seat again after a sign-in (F12): ready at once, also while the engine searches.
			Sinks.Many<SeatMessage> again = Sinks.many().multicast().directBestEffort();
			AtomicReference<List<String>> lastGo = new AtomicReference<>();
			// Held by an admin's pause (F24) until the next go or end; the owner may release it.
			Seat seat = new Seat(assign.gameId(), assign.color());
			Sinks.One<String> release = Sinks.one();
			AtomicBoolean holding = new AtomicBoolean();
			Flux<SeatMessage> conversation = engine.start(info -> options(engineName, info, assign))
				.then(engine.newGame())
				.thenMany(Flux.concat(Mono.just(new Ready(assign.gameId(), assign.color())),
						messages.map(message -> {
							// a re-assign or a repeated go after a lost connection is no next message: pondering goes on
							boolean next = true;
							switch (message) {
								case End end -> {
									// an end while the engine thinks stops the search, so that quit follows at once
									ended.set(true);
									stopped.tryEmitNext(searches.get());
									unhold(seat, release, holding);
								}
								case Hold hold -> {
									if (!holding.getAndSet(true)) {
										LOG.info("Game {}: held by a pause on the server; {} stays loaded", assign.gameId(),
												engineName);
									}
									held.put(seat, release);
									heldChanged();
								}
								// a go for the position of the last one is answered again, not searched again
								case Go go -> {
									unhold(seat, release, holding);
									if (!go.moves().equals(lastGo.getAndSet(go.moves()))) {
										searches.incrementAndGet();
									}
									else {
										next = false;
									}
								}
								case Assign reassign -> {
									LOG.info("Game {}: the server assigned {} again; the engine plays on", assign.gameId(),
											assign.color().name().toLowerCase());
									again.tryEmitNext(new Ready(assign.gameId(), assign.color()));
									next = false;
								}
								case Stop stop -> stopped.tryEmitNext(searches.get());
								default -> {
								}
							}
							long arrival = next ? arrivals.incrementAndGet() : arrivals.get();
							if (next) {
								arrived.tryEmitNext(arrival);
							}
							return new Received(message, searches.get(), arrival);
						})
							.takeUntil(received -> received.message() instanceof End)
							// The server's messages are read as they arrive, while a search runs: a stop must not
							// wait for the search it stops, and pondering ends when the next message arrives.
							.onBackpressureBuffer()
							.concatMap(received -> handle(seating, received.message(),
									stopped.asFlux().filter(search -> search == received.search()),
									arrived.asFlux().filter(arrival -> arrival > received.arrival()).next().then()))))
				.onErrorResume(error -> Flux.just(end(assign, failure(engine, error))))
				.doFinally(signal -> {
					done.tryEmitEmpty();
					held.remove(seat, release);
					heldChanged();
				});
			Mono<SeatMessage> exited = engine.run()
				.then(Mono.defer(() -> ended.get() ? Mono.<SeatMessage>empty()
						: Mono.just(end(assign, engine.name() + " exited during the game"))))
				.takeUntilOther(done.asMono());
			// After a sign-in the seat waits for its assign; one that does not come means the game is over for it.
			// A held seat waits longer (F24): the server assigns it again also while its pause lasts, but may take a
			// while after an update (F53). Without an assign the server has ended the game meanwhile.
			Flux<SeatMessage> orphaned = Flux.merge(signIns.map(signIn -> Boolean.TRUE),
					again.asFlux().map(ready -> Boolean.FALSE))
				.switchMap(waiting -> {
					if (!waiting) {
						return Mono.<SeatMessage>empty();
					}
					Duration limit = holding.get() ? properties.heldReassignTimeout() : properties.reassignTimeout();
					return Mono.delay(limit)
						.map(late -> end(assign, "the server did not assign the seat again within " + limit.toSeconds()
								+ " s after the sign-in"));
				});
			Mono<SeatMessage> released = release.asMono().map(reason -> {
				LOG.info("Game {}: the held seat of {} is released: {}", assign.gameId(), engineName, reason);
				return end(assign, reason);
			});
			return Flux.merge(conversation, exited, again.asFlux().takeUntilOther(done.asMono()),
					orphaned.takeUntilOther(done.asMono()), released.takeUntilOther(done.asMono()))
				.takeUntil(End.class::isInstance);
		});
	}

	private Flux<SeatMessage> handle(Seating seating, SeatMessage message, Flux<Long> stops, Mono<Void> next) {
		Assign assign = seating.assign();
		Engine engine = seating.engine();
		return switch (message) {
			case Go go -> go(seating, go, stops, next);
			case End end -> {
				LOG.info("Game {}: {} ({}, {})", assign.gameId(), end.result() == null ? "not counted" : end.result().pgn(),
						end.termination() == null ? "" : end.termination().pgn(), end.reason());
				if (seating.pondering().getAndSet(null) != null) {
					engine.stop();
				}
				yield quit(engine).thenMany(Flux.empty());
			}
			// held by a pause (F24): pondering stops, the engine stays loaded with its hash
			case Stop _, Hold _ -> seating.pondering().getAndSet(null) != null
					? engine.stopPondering().thenMany(Flux.empty())
					: Flux.empty();
			// answered with ready as it arrived
			case Assign reassign -> Flux.empty();
			default -> {
				LOG.warn("Game {}: ignoring {}", assign.gameId(), message);
				yield Flux.empty();
			}
		};
	}

	private Flux<SeatMessage> go(Seating seating, Go go, Flux<Long> stops, Mono<Void> next) {
		Assign assign = seating.assign();
		Engine engine = seating.engine();
		Optional<List<UciMove>> parsed = moves(go.moves());
		if (parsed.isEmpty()) {
			return Flux.just(end(assign, "the server sent a move that is not UCI notation"));
		}
		List<UciMove> moves = parsed.get();
		Answered answered = seating.answered().get();
		if (answered != null && answered.moves().equals(go.moves())) {
			// The server asks again after a lost connection: the move is the same, and pondering goes on.
			LOG.info("Game {}: go for a position already answered; sending {} again", assign.gameId(),
					answered.bestMove().move());
			return Flux.just(answered.bestMove());
		}
		String conflict = conflict(go);
		if (conflict != null) {
			return Flux.just(end(assign, conflict));
		}
		String position = UciCommands.position(seating.start(), moves);
		String goLine = UciCommands.go(Duration.ofMillis(go.whiteMs()), Duration.ofMillis(go.blackMs()),
				Duration.ofMillis(go.whiteIncrementMs()), Duration.ofMillis(go.blackIncrementMs()), go.movesToGo(),
				go.moveTimeMs() == null ? null : Duration.ofMillis(go.moveTimeMs()));
		long remaining = assign.color() == Color.WHITE ? go.whiteMs() : go.blackMs();
		Duration limit = Duration.ofMillis(Math.max(0, remaining)).plus(catalog.engines().uci().bestmoveGrace()).plus(PATIENCE);
		return Flux.defer(() -> {
			List<UciMove> expected = seating.pondering().getAndSet(null);
			boolean hit = moves.equals(expected);
			// After a ponder miss the pondering search is stopped and its bestmove dropped before the new search.
			Mono<Void> before = expected != null && !hit ? engine.stopPondering().cache() : Mono.empty();
			if (expected != null) {
				LOG.debug("Game {}: {}", assign.gameId(), hit ? "ponderhit" : "ponder miss, stopping");
			}
			AtomicBoolean halted = new AtomicBoolean();
			AtomicReference<Engine.BestMove> played = new AtomicReference<>();
			Sinks.Empty<Void> halting = Sinks.empty();
			// Subscribed first: it writes position and go, so a stop always follows the go it stops. After a stop
			// the engine has quit-timeout to answer; its late bestmove must not answer the next go.
			Mono<Engine.BestMove> answer = before.then(hit ? engine.ponderhit(limit) : engine.go(position, goLine, limit))
				.timeout(halting.asMono().then(Mono.delay(catalog.engines().uci().quitTimeout())))
				.cache();
			Mono<SeatMessage> best = answer.filter(move -> !halted.get())
				.<SeatMessage>map(move -> {
					if (UciMove.parse(move.move()).isEmpty()) {
						return end(assign, engine.name() + " answered bestmove '" + printable(move.move())
								+ "', which is not UCI notation");
					}
					String reply = assign.pondering() && move.ponder() != null
							&& UciMove.parse(move.ponder()).isPresent() ? move.ponder() : null;
					played.set(new Engine.BestMove(move.move(), move.took(), reply));
					var bestMove = new BestMove(assign.gameId(), assign.color(), move.move(), move.took().toMillis(), reply);
					seating.answered().set(new Answered(go.moves(), bestMove));
					return bestMove;
				})
				.onErrorResume(TimeoutException.class, timeout -> halted.get()
						? Mono.just(end(assign, engine.name() + " did not answer bestmove after stop"))
						: Mono.error(timeout));
			// The output ends with the search, before the throttle: the throttle then still sends the newest line it
			// holds, often the deepest, and a search shorter than the info interval is not left without analysis.
			Flux<SeatMessage> infos = before.onErrorComplete()
				.thenMany(engine.lines())
				.takeUntilOther(answer.onErrorComplete())
				.filter(line -> line.startsWith("info "))
				.mapNotNull(line -> InfoParser.parse(line, assign.gameId(), assign.color(), moves.size()).orElse(null))
				.transform(lines -> throttled(lines, assign))
				.filter(info -> !halted.get())
				.cast(SeatMessage.class);
			// A stopped search still ends with its bestmove, which is dropped.
			Mono<SeatMessage> halt = stops.next().doOnNext(stop -> {
				halted.set(true);
				LOG.info("Game {}: the search was stopped", assign.gameId());
				engine.stop();
				halting.tryEmitEmpty();
			}).takeUntilOther(answer.onErrorComplete()).then(Mono.empty());
			// After ponderhit the engine may answer at once, so its newest analysis while pondering counts as the
			// analysis of this search.
			Flux<SeatMessage> carried = hit ? Flux.fromIterable(seating.takePonderInfos()) : Flux.empty();
			// The search is subscribed first; its bestmove is sent after its last info, which the server counts only
			// before the move.
			Mono<SeatMessage> searching = answer.onErrorComplete().then(Mono.empty());
			return Flux.concat(carried, Flux.merge(searching, infos, halt), best).concatWith(Flux.defer(() -> {
				Engine.BestMove move = played.get();
				return move == null || move.ponder() == null ? Flux.empty() : ponder(seating, go, moves, move, next);
			}));
		});
	}

	/** Why a {@code go} cannot be sent to an engine, or {@code null}: its fields of F35 contradict each other. */
	static String conflict(Go go) {
		if (go.moveTimeMs() != null && go.movesToGo() != null) {
			return "the server sent both a time per move and moves to the control";
		}
		if (go.moveTimeMs() != null && go.moveTimeMs() <= 0) {
			return "the server sent a time per move that is not positive";
		}
		if (go.movesToGo() != null && go.movesToGo() < 1) {
			return "the server sent moves to the control below 1";
		}
		return null;
	}

	/**
	 * Lets the engine think on the opponent's time, in the position after its move and the reply it expects,
	 * with the clocks of the last {@code go}, its own less the time it took and plus its increment. Its {@code info} is sent, marked as
	 * pondering, until the server's next message arrives; that message decides between {@code ponderhit} and
	 * {@code stop}.
	 */
	private Flux<SeatMessage> ponder(Seating seating, Go go, List<UciMove> moves, Engine.BestMove move,
			Mono<Void> next) {
		Assign assign = seating.assign();
		Engine engine = seating.engine();
		List<UciMove> line = new ArrayList<>(moves);
		line.add(UciMove.parse(move.move()).orElseThrow());
		line.add(UciMove.parse(move.ponder()).orElseThrow());
		List<UciMove> expected = List.copyOf(line);
		boolean white = assign.color() == Color.WHITE;
		String position = UciCommands.position(seating.start(), expected);
		// The mover's clock as the server will show it, near enough: the last go's time, less the time the move
		// took, plus the increment.
		long took = move.took().toMillis();
		// In a stage with moves the engine has one move fewer to the control; at the control the next stage's time is
		// not known here, so the ponder search goes without movestogo (F35). A time per move stays the same.
		Integer movesToGo = go.movesToGo() == null || go.movesToGo() <= 1 ? null : go.movesToGo() - 1;
		String goPonder = UciCommands.goPonder(
				Duration.ofMillis(white ? go.whiteMs() - took + go.whiteIncrementMs() : go.whiteMs()),
				Duration.ofMillis(white ? go.blackMs() : go.blackMs() - took + go.blackIncrementMs()),
				Duration.ofMillis(go.whiteIncrementMs()), Duration.ofMillis(go.blackIncrementMs()), movesToGo,
				go.moveTimeMs() == null ? null : Duration.ofMillis(go.moveTimeMs()));
		Flux<SeatMessage> infos = engine.lines()
			.filter(text -> text.startsWith("info "))
			.mapNotNull(text -> InfoParser.parse(text, assign.gameId(), assign.color(), expected.size(), true)
				.orElse(null))
			.filter(info -> inRange(info, assign))
			.doOnNext(seating::keepPonderInfo)
			.transform(lines -> throttled(lines, assign))
			.cast(SeatMessage.class);
		Mono<SeatMessage> pondering = Mono.fromRunnable(() -> {
			seating.takePonderInfos();
			seating.pondering().set(expected);
			LOG.debug("Game {}: pondering on {}", assign.gameId(), move.ponder());
			engine.ponder(position, goPonder);
		});
		// The infos listen before the engine is told to ponder.
		return Flux.merge(infos, pondering).takeUntilOther(next);
	}

	/**
	 * At most one {@code info} per line of the MultiPV and interval, the newest; lines beyond the assign's MultiPV
	 * are dropped. Throttled per line, because engines write the lines of one depth right after each other.
	 */
	private Flux<Info> throttled(Flux<Info> infos, Assign assign) {
		return infos.filter(info -> inRange(info, assign))
			.groupBy(info -> info.multiPv() == null ? 1 : info.multiPv())
			.flatMap(line -> line.sample(properties.infoInterval()), MAX_MULTI_PV);
	}

	private static boolean inRange(Info info, Assign assign) {
		return info.multiPv() == null || info.multiPv() >= 1 && info.multiPv() <= assign.lines();
	}

	private static Optional<List<UciMove>> moves(List<String> moves) {
		List<UciMove> parsed = new ArrayList<>();
		for (String move : moves) {
			Optional<UciMove> uci = move == null ? Optional.empty() : UciMove.parse(move);
			if (uci.isEmpty()) {
				return Optional.empty();
			}
			parsed.add(uci.get());
		}
		return Optional.of(List.copyOf(parsed));
	}

	private Mono<Void> quit(Engine engine) {
		Duration timeout = catalog.engines().uci().quitTimeout();
		return Mono.fromRunnable(engine::quit)
			.then(engine.exited()
				.timeout(timeout, Mono.fromRunnable(
						() -> LOG.warn("{} did not exit within {} after quit, ending it", engine.name(), timeout))));
	}

	private Map<String, String> options(String engineName) {
		return catalog.engines().engine(engineName).map(EngineProperties.Engine::options).orElse(Map.of());
	}

	/**
	 * The configured options, with {@code MultiPV}, {@code Ponder} and {@code UCI_Chess960} from the assign when the
	 * engine has them,
	 * and {@code UCI_ShowWDL} on when the engine has it and the configuration does not set it.
	 * Fails with an {@link EngineException} when the assign needs an option the engine lacks, which the server
	 * should have checked already.
	 */
	private Map<String, String> options(String engineName, EngineInfo info, Assign assign) {
		boolean multiPv = info.option("MultiPV")
			.filter(option -> option instanceof UciOption.Spin spin && spin.max() >= assign.lines())
			.isPresent();
		if (assign.lines() > 1 && !multiPv) {
			throw new EngineException(engineName + " cannot search " + assign.lines() + " lines: it has no MultiPV "
					+ "option up to " + assign.lines());
		}
		if (assign.pondering() && info.option("Ponder").filter(UciOption.Check.class::isInstance).isEmpty()) {
			throw new EngineException(engineName + " cannot ponder: it has no Ponder option");
		}
		boolean chess960 = assign.rules() == Variant.CHESS960;
		if (chess960 && info.option("UCI_Chess960").filter(UciOption.Check.class::isInstance).isEmpty()) {
			throw new EngineException(engineName + " cannot play Chess960: it has no UCI_Chess960 option");
		}
		Map<String, String> options = new LinkedHashMap<>(options(engineName));
		setting(info, options, "MultiPV", Integer.toString(assign.lines()));
		setting(info, options, "Ponder", Boolean.toString(assign.pondering()));
		// also off for a standard game: an engine process may have played a Chess960 game before
		setting(info, options, "UCI_Chess960", Boolean.toString(chess960));
		if (options.keySet().stream().noneMatch(key -> key.strip().equalsIgnoreCase("UCI_ShowWDL"))) {
			setting(info, options, "UCI_ShowWDL", "true");
		}
		return options;
	}

	private static void setting(EngineInfo info, Map<String, String> options, String name, String value) {
		info.option(name).ifPresent(option -> {
			options.keySet().removeIf(key -> key.strip().equalsIgnoreCase(name));
			options.put(option.name(), value);
		});
	}

	private static String failure(Engine engine, Throwable error) {
		return switch (error) {
			case EngineExitedException exited -> engine.name() + " exited during the game";
			case TimeoutException timeout -> engine.name() + " did not answer bestmove in time";
			case EngineException failed -> failed.getMessage();
			default -> engine.name() + " failed: " + error.getClass().getSimpleName();
		};
	}

	/** The seat is no longer held: a go or an end arrived (F24). */
	private void unhold(Seat seat, Sinks.One<String> release, AtomicBoolean holding) {
		if (holding.getAndSet(false)) {
			held.remove(seat, release);
			heldChanged();
		}
	}

	private static End end(Assign assign, String reason) {
		LOG.warn("Game {}: ending the seat, {}", assign.gameId(), reason);
		return new End(assign.gameId(), assign.color(), null, null, reason);
	}

	private static String printable(String text) {
		String clean = text.replaceAll("\\p{Cntrl}", " ");
		return clean.length() > 20 ? clean.substring(0, 20) + "..." : clean;
	}

	record Seat(UUID gameId, Color color) {
	}

	/** The last position the engine answered, as the server's moves, and its {@code bestmove}. */
	private record Answered(List<String> moves, BestMove bestMove) {
	}

	/**
	 * A message from the server with the number of the search it belongs to and its own number, both counted as
	 * it arrives.
	 */
	private record Received(SeatMessage message, long search, long arrival) {
	}

	/**
	 * One seat's engine and assignment, and the moves of the position the engine ponders, if it does. Made per
	 * subscription.
	 */
	private record Seating(Engine engine, Assign assign, Fen start, AtomicReference<List<UciMove>> pondering,
			Map<Integer, Info> ponderInfos, AtomicReference<Answered> answered) {

		Seating(Engine engine, Assign assign, Fen start) {
			this(engine, assign, start, new AtomicReference<>(), new ConcurrentHashMap<>(), new AtomicReference<>());
		}

		/** Keeps the newest output while pondering, per line of the MultiPV. */
		void keepPonderInfo(Info info) {
			ponderInfos.put(info.multiPv() == null ? 1 : info.multiPv(), info);
		}

		/** The newest output of the pondering, per line, as output of a normal search; forgets it. */
		List<SeatMessage> takePonderInfos() {
			List<SeatMessage> infos = new ArrayList<>();
			new TreeMap<>(ponderInfos).forEach((line, info) -> {
				ponderInfos.remove(line);
				infos.add(new Info(info.gameId(), info.color(), info.ply(), info.multiPv(), info.depth(), info.selDepth(),
						info.score(), info.nodes(), info.nps(), info.timeMs(), info.pv()));
			});
			return infos;
		}
	}
}
