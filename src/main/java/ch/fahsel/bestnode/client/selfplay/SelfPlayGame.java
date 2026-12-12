package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.engine.Engine;
import ch.fahsel.bestnode.client.engine.EngineExitedException;
import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.Fen;
import ch.fahsel.bestnode.client.engine.UciCommands;
import ch.fahsel.bestnode.client.engine.UciMove;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * One game between the two configured engines: handshake, the moves with their clocks, the end by the rules,
 * by time, by an illegal move or by an engine that exits, then {@code quit}. Each side runs in a process of its
 * own, also when both sides are the same engine.
 */
public class SelfPlayGame {

	private static final Logger LOG = LoggerFactory.getLogger(SelfPlayGame.class);

	private final SelfPlayProperties settings;

	private final EngineProperties engines;

	private final EngineLauncher launcher;

	/**
	 * @throws IllegalArgumentException when self-play names an engine that is not configured
	 */
	public SelfPlayGame(SelfPlayProperties settings, EngineProperties engines, EngineLauncher launcher) {
		this.settings = settings;
		this.engines = engines;
		this.launcher = launcher;
		if (settings.enabled()) {
			configured("bestnode.selfplay.white", settings.white());
			configured("bestnode.selfplay.black", settings.black());
		}
	}

	/**
	 * Plays the game once subscribed. Emits the record once both engines have exited after {@code quit}, or the
	 * quit timeout has passed and they are ended. Fails when an engine cannot be started or fails its handshake.
	 * Cancelling ends both engines and their children.
	 */
	public Mono<GameRecord> play() {
		return Mono.defer(() -> {
			Engine white = launcher.launch(settings.white());
			Engine black = launcher.launch(settings.black());
			ZonedDateTime started = ZonedDateTime.now();
			Mono<GameRecord> game = Mono.zip(white.start(options(settings.white())), black.start(options(settings.black())))
				.flatMap(infos -> white.newGame()
					.then(black.newGame())
					.then(moves(white, black))
					.map(end -> record(started, infos.getT1(), infos.getT2(), end)))
				.flatMap(record -> quit(white, black).thenReturn(record));
			// the engines' processes are branches of the game: they end with it, and a failed start fails it
			return Flux.merge(Mono.when(white.run(), black.run()).then(Mono.<GameRecord>empty()), game).next();
		});
	}

	private Mono<State> moves(Engine white, Engine black) {
		Fen start = settings.start();
		State first = new State(List.of(), Clocks.start(settings.time(), settings.increment()),
				Position.of(start, List.of()).outcome().orElse(null));
		return Mono.just(first)
			.expand(state -> state.outcome() != null ? Mono.empty() : move(state, white, black))
			.last()
			.doOnNext(end -> LOG.info("{} vs {}: {} by {}", white.name(), black.name(), end.outcome().result(),
					end.outcome().reason()));
	}

	private Mono<State> move(State state, Engine white, Engine black) {
		Fen start = settings.start();
		Position position = Position.of(start, state.moves());
		Color side = position.sideToMove();
		Engine engine = side == Color.WHITE ? white : black;
		Duration remaining = state.clocks().remaining(side);
		Duration grace = engines.uci().bestmoveGrace();
		String positionLine = UciCommands.position(start, state.moves());
		String go = UciCommands.go(state.clocks().white(), state.clocks().black(), settings.increment(), settings.increment());
		return engine.go(positionLine, go, remaining.plus(grace))
			.map(best -> after(state, position, side, engine, best))
			.onErrorResume(TimeoutException.class, ex -> Mono.just(state.ended(Outcome.win(side.opponent(),
					Termination.TIME_FORFEIT, side + " (" + engine.name() + ") did not move within " + remaining))))
			.onErrorResume(EngineExitedException.class, ex -> Mono.just(state.ended(Outcome.win(side.opponent(),
					Termination.ABANDONED, side + " (" + engine.name() + ") exited during the game"))));
	}

	private State after(State state, Position position, Color side, Engine engine, Engine.BestMove best) {
		Duration remaining = state.clocks().remaining(side);
		if (best.took().compareTo(remaining) > 0) {
			return state.ended(Outcome.win(side.opponent(), Termination.TIME_FORFEIT,
					side + " (" + engine.name() + ") took " + best.took() + " with " + remaining + " left"));
		}
		Optional<UciMove> move = UciMove.parse(best.move()).filter(position::isLegal);
		if (move.isEmpty()) {
			return state.ended(Outcome.win(side.opponent(), Termination.RULES_INFRACTION,
					side + " (" + engine.name() + ") played " + best.move() + ", which is not a legal move"));
		}
		List<UciMove> moves = new ArrayList<>(state.moves());
		moves.add(move.get());
		Clocks clocks = state.clocks().after(side, best.took());
		LOG.info("{}. {} {}: {} in {} ms, {}", (moves.size() + 1) / 2, side, engine.name(), move.get(),
				best.took().toMillis(), clocks);
		return new State(moves, clocks, Position.of(settings.start(), moves).outcome().orElse(null));
	}

	private Mono<Void> quit(Engine white, Engine black) {
		Duration timeout = engines.uci().quitTimeout();
		return Mono.fromRunnable(() -> {
			white.quit();
			black.quit();
		}).then(Mono.when(white.exited(), black.exited()).timeout(timeout,
				Mono.fromRunnable(() -> LOG.warn("The engines did not exit within {} after quit, ending them", timeout))));
	}

	private GameRecord record(ZonedDateTime started, EngineInfo whiteInfo, EngineInfo blackInfo, State end) {
		Fen start = settings.start();
		return new GameRecord(settings.white(), settings.black(), whiteInfo.name(), blackInfo.name(), started,
				settings.time(), settings.increment(), start, end.moves(), Position.of(start, end.moves()).san(),
				end.outcome());
	}

	private Map<String, String> options(String engine) {
		return engines.engine(engine).map(EngineProperties.Engine::options).orElse(Map.of());
	}

	private void configured(String property, String engine) {
		if (engines.engine(engine).isEmpty()) {
			throw new IllegalArgumentException(property + " names no configured engine: " + engine);
		}
	}

	/** The game so far: the moves, the clocks, and its end once it has one. */
	private record State(List<UciMove> moves, Clocks clocks, Outcome outcome) {

		State ended(Outcome end) {
			return new State(moves, clocks, end);
		}
	}
}
