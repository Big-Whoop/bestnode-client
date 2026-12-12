package ch.fahsel.bestnode.client.selfplay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.EngineException;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.process.reactive.ReactiveProcessRunner;
import com.github.bhlangonijr.chesslib.game.Game;
import com.github.bhlangonijr.chesslib.pgn.PgnHolder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.Disposable;

class SelfPlayGameTests {

	private static final Duration WAIT = Duration.ofSeconds(120);

	private final ReactiveProcessRunner runner = new ReactiveProcessRunner();

	@TempDir
	Path directory;

	@AfterEach
	void closeRunner() {
		runner.close();
	}

	/** Random moves from both sides until the rules end the game; the PGN reads back with the same moves. */
	@Test
	void playsAGameToItsEndAndWritesItAsPgn() throws Exception {
		Path pids = directory.resolve("pids");
		EngineProperties engines = engines(FakeEngines.engine("fake", "--pid-file", pids.toString()));
		SelfPlayGame game = new SelfPlayGame(settings("fake", "fake", Duration.ofSeconds(60), null), engines, launcher(engines));

		GameRecord record = game.play().block(WAIT);

		assertThat(record.outcome().termination()).isEqualTo(Termination.NORMAL);
		assertThat(record.moves()).isNotEmpty();
		assertThat(record.whiteEngine()).startsWith("FakeEngine ").isNotEqualTo(record.blackEngine());
		assertThat(FakeEngines.pids(pids)).hasSize(2).doesNotHaveDuplicates();

		Path file = directory.resolve(Pgn.fileName(record));
		Files.writeString(file, Pgn.text(record, "test"));
		PgnHolder holder = new PgnHolder(file.toString());
		holder.loadPgn();
		Game read = holder.getGames().getFirst();
		read.loadMoveText();
		assertThat(read.getHalfMoves().stream().map(Object::toString).toList())
			.isEqualTo(record.moves().stream().map(Object::toString).toList());
		assertThat(read.getResult().getDescription()).isEqualTo(record.outcome().result());
	}

	/** Both engines got the same command lines, and each {@code go} carries the clocks after the moves so far. */
	@Test
	void sendsTheClocksWithEveryGo() {
		Path log = directory.resolve("received");
		EngineProperties engines = engines(FakeEngines.engine("fake", "--log", log.toString(), "--slow", "20"));
		SelfPlayGame game = new SelfPlayGame(settings("fake", "fake", Duration.ofSeconds(10), null), engines, launcher(engines));

		GameRecord record = game.play().block(WAIT);

		Pattern go = Pattern.compile("go wtime (\\d+) btime (\\d+) winc 1000 binc 1000");
		List<long[]> clocks = new ArrayList<>();
		for (String line : FakeEngines.received(log)) {
			Matcher matcher = go.matcher(line);
			if (matcher.matches()) {
				clocks.add(new long[] { Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)) });
			}
		}
		assertThat(clocks).hasSize(record.moves().size());
		assertThat(clocks.getFirst()).containsExactly(10_000, 10_000);
		// white's first move took at least 20 ms and earned a second
		assertThat(clocks.get(1)[0]).isBetween(10_000L, 10_980L);
		assertThat(clocks.get(1)[1]).isEqualTo(10_000);
	}

	@Test
	void anEngineThatTakesTooLongLosesOnTime() {
		EngineProperties engines = engines(FakeEngines.engine("fake"), FakeEngines.engine("late", "--late-after", "2"));
		SelfPlayGame game = new SelfPlayGame(settings("fake", "late", Duration.ofSeconds(2), null), engines, launcher(engines));

		GameRecord record = game.play().block(WAIT);

		assertThat(record.outcome().result()).isEqualTo("1-0");
		assertThat(record.outcome().termination()).isEqualTo(Termination.TIME_FORFEIT);
		assertThat(record.moves()).hasSize(5);
	}

	@Test
	void anEngineThatPlaysAnIllegalMoveLoses() {
		EngineProperties engines = engines(FakeEngines.engine("cheat", "--illegal-after", "1"), FakeEngines.engine("fake"));
		SelfPlayGame game = new SelfPlayGame(settings("cheat", "fake", Duration.ofSeconds(60), null), engines, launcher(engines));

		GameRecord record = game.play().block(WAIT);

		assertThat(record.outcome()).isEqualTo(Outcome.win(Color.BLACK, Termination.RULES_INFRACTION,
				"white (cheat) played a1a1, which is not a legal move"));
		assertThat(record.moves()).hasSize(2);
	}

	@Test
	void anEngineThatExitsLosesByAbandonment() {
		EngineProperties engines = engines(FakeEngines.engine("fake"), FakeEngines.engine("crash", "--exit-after", "1"));
		SelfPlayGame game = new SelfPlayGame(settings("fake", "crash", Duration.ofSeconds(60), null), engines, launcher(engines));

		GameRecord record = game.play().block(WAIT);

		assertThat(record.outcome()).isEqualTo(Outcome.win(Color.WHITE, Termination.ABANDONED,
				"black (crash) exited during the game"));
		assertThat(record.moves()).hasSize(3);
	}

	@Test
	void aGameFromASetUpPositionEndsByItsRules() {
		EngineProperties engines = engines(FakeEngines.engine("fake"));
		SelfPlayGame mate = new SelfPlayGame(settings("fake", "fake", Duration.ofSeconds(60), "6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1"),
				engines, launcher(engines));
		SelfPlayGame over = new SelfPlayGame(settings("fake", "fake", Duration.ofSeconds(60), "7k/8/6Q1/8/8/8/8/6K1 b - - 0 1"),
				engines, launcher(engines));

		GameRecord mated = mate.play().block(WAIT);
		GameRecord stalemate = over.play().block(WAIT);

		assertThat(mated.outcome()).isEqualTo(Outcome.win(Color.WHITE, Termination.NORMAL, "checkmate"));
		assertThat(mated.san()).containsExactly("Ra8#");
		assertThat(stalemate.outcome()).isEqualTo(Outcome.draw("stalemate"));
		assertThat(stalemate.moves()).isEmpty();
	}

	@Test
	void anEngineThatIgnoresQuitIsEnded() {
		Path pids = directory.resolve("pids");
		EngineProperties engines = engines(FakeEngines.engine("stubborn", "--ignore-quit", "--pid-file", pids.toString()));
		SelfPlayGame game = new SelfPlayGame(settings("stubborn", "stubborn", Duration.ofSeconds(60),
				"6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1"), engines, launcher(engines));

		GameRecord record = game.play().block(WAIT);

		assertThat(record.outcome().reason()).isEqualTo("checkmate");
		assertAllEnded(pids, 2);
	}

	/** Cancelling the game, as stopping the client does, ends both engines and their children. */
	@Test
	void cancellingTheGameEndsTheEnginesAndTheirChildren() {
		Path pids = directory.resolve("pids");
		EngineProperties engines = engines(FakeEngines.engine("thinker", "--late-after", "0", "--pid-file", pids.toString(),
				"--child", FakeEngines.source().toString()));
		SelfPlayGame game = new SelfPlayGame(settings("thinker", "thinker", Duration.ofMinutes(10), null), engines, launcher(engines));

		Disposable playing = game.play().subscribe();
		try {
			await().atMost(WAIT).until(() -> FakeEngines.pids(pids).size() == 4);
		}
		finally {
			playing.dispose();
		}

		assertAllEnded(pids, 4);
	}

	@Test
	void anEngineThatCannotStartFailsTheGame() {
		EngineProperties engines = engines(FakeEngines.engine("fake", Map.of("Threads", "0")));
		SelfPlayGame game = new SelfPlayGame(settings("fake", "fake", Duration.ofSeconds(60), null), engines, launcher(engines));

		assertThatThrownBy(() -> game.play().block(WAIT)).isInstanceOf(EngineException.class)
			.hasMessageContaining("Threads takes 1 to 1024");
	}

	@Test
	void selfPlayNamesOnlyConfiguredEngines() {
		EngineProperties engines = engines(FakeEngines.engine("fake"));

		assertThatThrownBy(() -> new SelfPlayGame(settings("fake", "stockfish", Duration.ofSeconds(1), null), engines,
				launcher(engines))).hasMessage("bestnode.selfplay.black names no configured engine: stockfish");
	}

	private static void assertAllEnded(Path pids, int count) {
		assertThat(FakeEngines.pids(pids)).hasSize(count);
		await().atMost(WAIT).untilAsserted(() -> assertThat(FakeEngines.pids(pids)).allSatisfy(pid ->
				assertThat(ProcessHandle.of(pid).map(ProcessHandle::isAlive)).isIn(Optional.empty(), Optional.of(false))));
	}

	private EngineLauncher launcher(EngineProperties engines) {
		return new EngineLauncher(runner, () -> engines);
	}

	private static EngineProperties engines(EngineProperties.Engine... engines) {
		return new EngineProperties(List.of(engines), FakeEngines.LIMITS);
	}

	private SelfPlayProperties settings(String white, String black, Duration time, String fen) {
		return new SelfPlayProperties(true, white, black, time, Duration.ofSeconds(1), fen, directory);
	}
}
