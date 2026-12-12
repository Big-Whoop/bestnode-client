package ch.fahsel.bestnode.client.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.process.reactive.ReactiveProcessRunner;
import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.Side;
import com.github.bhlangonijr.chesslib.move.Move;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class EngineTests {

	private static final Duration WAIT = Duration.ofSeconds(60);

	private final ReactiveProcessRunner runner = new ReactiveProcessRunner();

	@TempDir
	Path directory;

	@AfterEach
	void closeRunner() {
		runner.close();
	}

	@Test
	void readsTheEngineAndSetsItsOptions() {
		Path log = directory.resolve("received");
		Map<String, String> options = new LinkedHashMap<>();
		options.put("Hash", "64");
		options.put("Skill Level", "5");
		Engine engine = launch(FakeEngines.engine("fake", options, "--log", log.toString()));

		EngineInfo info = session(engine, engine.start(options)).block(WAIT);

		assertThat(info.name()).startsWith("FakeEngine");
		assertThat(info.option("MultiPV")).contains(new UciOption.Spin("MultiPV", 1, 1, 256));
		assertThat(FakeEngines.received(log)).containsExactly("uci", "setoption name Hash value 64",
				"setoption name Skill Level value 5", "isready", "quit");
	}

	@Test
	void anUnknownOptionOrAWrongValueStopsTheStartAndSendsNoOption() {
		Path log = directory.resolve("received");
		Engine engine = launch(FakeEngines.engine("fake", "--log", log.toString()));

		Mono<EngineInfo> start = session(engine, engine.start(Map.of("Hash", "0")));

		assertThatThrownBy(() -> start.block(WAIT)).isInstanceOf(EngineException.class)
			.hasMessageContaining("fake: Hash takes 1 to 33554432, not 0");
		assertThat(FakeEngines.received(log)).doesNotContain("isready").noneMatch(line -> line.startsWith("setoption"));
	}

	@Test
	void anEngineThatDoesNotFinishItsHandshakeIsEnded() {
		Path pids = directory.resolve("pids");
		Engine engine = launch(FakeEngines.engine("silent", "--silent-handshake", "--pid-file", pids.toString(),
				"--child", FakeEngines.source().toString()), FakeEngines.LIMITS.withHandshakeTimeout(Duration.ofSeconds(5)));

		Mono<EngineInfo> start = Flux.merge(engine.run().then(Mono.<EngineInfo>empty()), engine.start(Map.of())).next();

		assertThatThrownBy(() -> start.block(WAIT)).isInstanceOf(EngineException.class)
			.hasMessageContaining("silent did not answer uci with uciok within PT5S");
		assertThat(FakeEngines.pids(pids)).hasSize(2);
		await().atMost(WAIT).untilAsserted(() -> assertThat(FakeEngines.pids(pids)).allSatisfy(pid ->
				assertThat(ProcessHandle.of(pid).map(ProcessHandle::isAlive)).isIn(Optional.empty(), Optional.of(false))));
	}

	@Test
	void anEngineThatDoesNotGetReadyIsEnded() {
		Engine engine = launch(FakeEngines.engine("lazy", "--no-readyok"), FakeEngines.LIMITS.withHandshakeTimeout(Duration.ofSeconds(5)));

		Mono<EngineInfo> start = Flux.merge(engine.run().then(Mono.<EngineInfo>empty()), engine.start(Map.of())).next();

		assertThatThrownBy(() -> start.block(WAIT)).isInstanceOf(EngineException.class)
			.hasMessageContaining("lazy did not answer isready with readyok");
	}

	@Test
	void anEngineThatExitsFailsTheQuestionItWasAsked() {
		Engine engine = launch(FakeEngines.engine("quitter", "--exit-after", "0"));

		Mono<Engine.BestMove> move = Flux.merge(engine.run().then(Mono.<Engine.BestMove>empty()), engine.start(Map.of())
			.then(engine.go("position startpos", "go wtime 1000 btime 1000 winc 0 binc 0", WAIT))).next();

		assertThatThrownBy(() -> move.block(WAIT)).isInstanceOf(EngineExitedException.class);
	}

	@Test
	void readsThePonderMoveAndPondersUntilPonderhit() {
		Engine engine = launch(FakeEngines.engine("ponder", "--ponder", "--slow", "200"));

		Engine.BestMove move = session(engine, engine.start(Map.of()).then(engine.newGame())
			.then(engine.go("position startpos", "go wtime 1000 btime 1000 winc 0 binc 0", WAIT))
			.flatMap(best -> {
				engine.ponder("position startpos moves " + best.move() + " " + best.ponder(),
						"go ponder wtime 1000 btime 1000 winc 0 binc 0");
				return engine.ponderhit(WAIT);
			})).block(WAIT);

		assertThat(UciMove.parse(move.move())).isPresent();
		assertThat(UciMove.parse(move.ponder())).isPresent();
		assertThat(move.took()).isGreaterThanOrEqualTo(Duration.ofMillis(200));
	}

	@Test
	void stopsPonderingAndDropsTheBestMove() {
		Engine engine = launch(FakeEngines.engine("ponder", "--ponder"));

		Engine.BestMove move = session(engine, engine.start(Map.of()).then(engine.newGame())
			.then(Mono.fromRunnable(() -> engine.ponder("position startpos moves e2e4 e7e5",
					"go ponder wtime 1000 btime 1000 winc 0 binc 0")))
			.then(engine.stopPondering())
			.then(engine.go("position startpos moves e2e4 c7c5", "go wtime 1000 btime 1000 winc 0 binc 0", WAIT)))
			.block(WAIT);

		Board board = new Board();
		board.doMove(new Move("e2e4", Side.WHITE));
		board.doMove(new Move("c7c5", Side.BLACK));
		assertThat(board.legalMoves()).as("the answer to the new position, not the dropped one")
			.extracting(Move::toString)
			.contains(move.move());
	}

	@Test
	void answersBestmoveWithTheTimeItTook() {
		Engine engine = launch(FakeEngines.engine("slow", "--slow", "300"));

		Engine.BestMove move = session(engine, engine.start(Map.of()).then(engine.newGame())
			.then(engine.go("position startpos moves e2e4", "go wtime 1000 btime 1000 winc 0 binc 0", WAIT))).block(WAIT);

		assertThat(UciMove.parse(move.move())).isPresent();
		assertThat(move.took()).isGreaterThanOrEqualTo(Duration.ofMillis(300)).isLessThan(Duration.ofSeconds(30));
	}

	@Test
	void runsOnlyConfiguredEngines() {
		EngineLauncher launcher = new EngineLauncher(runner, () -> new EngineProperties(List.of(FakeEngines.engine("fake")), FakeEngines.LIMITS));

		assertThatThrownBy(() -> launcher.launch("/bin/sh")).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("No engine named /bin/sh is configured");
	}

	private Engine launch(EngineProperties.Engine definition) {
		return launch(definition, FakeEngines.LIMITS);
	}

	private Engine launch(EngineProperties.Engine definition, EngineProperties.Uci limits) {
		return new EngineLauncher(runner, () -> new EngineProperties(List.of(definition), limits)).launch(definition.name());
	}

	/** The question, with the engine running beside it; then {@code quit} and its exit. */
	private static <T> Mono<T> session(Engine engine, Mono<T> question) {
		Mono<T> askedThenQuit = question.flatMap(answer -> Mono.fromRunnable(engine::quit).then(engine.exited()).thenReturn(answer));
		return Flux.merge(engine.run().then(Mono.<T>empty()), askedThenQuit).next();
	}
}
