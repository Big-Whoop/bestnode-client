package ch.fahsel.bestnode.client.play;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.EngineException;
import ch.fahsel.bestnode.client.engine.EngineLauncher;
import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.process.reactive.ReactiveProcessRunner;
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
import ch.fahsel.bestnode.protocol.Limits;
import ch.fahsel.bestnode.protocol.Notation;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.Result;
import ch.fahsel.bestnode.protocol.SeatMessage;
import ch.fahsel.bestnode.protocol.Stop;
import ch.fahsel.bestnode.protocol.Termination;
import ch.fahsel.bestnode.protocol.TimeControl;
import ch.fahsel.bestnode.protocol.UciOption;
import ch.fahsel.bestnode.protocol.Variant;
import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.move.Move;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.Disposable;
import reactor.core.publisher.Sinks;

/** Assigned seats with the fake engine, without a network: the test plays the server. */
class GamesTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final UUID GAME = UUID.fromString("00000000-0000-0000-0000-000000000011");

	private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000012");

	/** What every fake engine costs, as if measured. */
	private static final Footprint FOOTPRINT = new Footprint(1, 100);

	private final ReactiveProcessRunner runner = new ReactiveProcessRunner();

	private final LocalMachine local = new LocalMachine();

	private final Sinks.Many<SeatMessage> server = Sinks.many().unicast().onBackpressureBuffer();

	private final Sinks.Many<Long> signIns = Sinks.many().multicast().directBestEffort();

	private final BlockingQueue<SeatMessage> sent = new LinkedBlockingQueue<>();

	private final List<SeatMessage> all = new CopyOnWriteArrayList<>();

	private Disposable playing;

	private Games games;

	@TempDir
	Path directory;

	@AfterEach
	void stop() {
		if (playing != null) {
			playing.dispose();
		}
		runner.close();
		local.close();
	}

	@Test
	void describesTheEngineWithItsTypedOptions() {
		Games games = games(FakeEngines.engine("fake", Map.of("Hash", "32")));

		EngineDescription description = games.describe("fake").block(WAIT);

		assertThat(description.name()).isEqualTo("fake");
		assertThat(description.idName()).startsWith("FakeEngine ");
		assertThat(description.options()).contains(new UciOption.Spin("Hash", 16, 1, 33554432),
				new UciOption.Combo("Style", "Normal", List.of("Solid", "Normal", "Risky")));
	}

	@Test
	void describesTheThreadsAndHashItPlaysWithAndItsFootprint() {
		EngineProperties.Engine fake = FakeEngines.engine("fake", Map.of("Hash", "32"));

		EngineDescription description = games(fake).describe("fake").block(WAIT);

		assertThat(description.hashMb()).as("configured").isEqualTo(32);
		assertThat(description.threads()).as("the engine's default").isEqualTo(1);
		assertThat(description.footprint()).isEqualTo(FOOTPRINT);
	}

	@Test
	void measuresTheThreadsAndPeakMemoryOfOneSearch() {
		Path log = directory.resolve("received");
		Games games = games(FakeEngines.engine("fake", Map.of("Threads", "3", "Hash", "32"), "--log", log.toString()));

		Games.Measured measured = games.measure("fake").block(WAIT);

		// the fake engine answers at once, too soon to tell its threads from its CPU time: its Threads count
		assertThat(measured.threads()).isEqualTo(3);
		assertThat(measured.memoryMb()).isPositive().isEqualTo(measured.memoryMb() / 10 * 10);
		assertThat(measured.estimated()).isEqualTo(!Files.isDirectory(Path.of("/proc/self")));
		assertThat(FakeEngines.received(log)).contains("position startpos", "go movetime 3000", "quit");
	}

	@Test
	void anEngineThatCannotStartFailsItsMeasurement() {
		Games games = games(new EngineProperties.Engine("gone", directory.resolve("missing").toString(), List.of(), null,
				Map.of(), true));

		assertThatThrownBy(() -> games.measure("gone").block(WAIT)).isInstanceOf(EngineException.class);
	}

	@Test
	void playsSixGamesOfOneEngineInSixProcessesAndRefusesASeventhBeyondTheLimits() {
		Path pids = directory.resolve("pids");
		play(limits(8, 6), FakeEngines.engine("fake", "--pid-file", pids.toString()));

		for (int i = 0; i < 6; i++) {
			server.tryEmitNext(new Assign(new UUID(0, 100 + i), Color.WHITE, "fake", Notation.START_FEN,
					new TimeControl(60_000, 0), "x"));
			next(Ready.class);
		}
		server.tryEmitNext(new Assign(new UUID(0, 200), Color.WHITE, "fake", Notation.START_FEN,
				new TimeControl(60_000, 0), "x"));

		assertThat(next(End.class).reason()).startsWith("over the client's limits: 7 threads");
		assertThat(FakeEngines.pids(pids)).hasSize(6).doesNotHaveDuplicates();
	}

	@Test
	void gamesOfEntriesThatJoinedByThemselvesStayWithinTheAutoJoinShare() {
		// 4 threads, of them 2 for auto-joined games
		play(new Limits(4, 800, 50), FakeEngines.engine("fake"));
		for (int i = 0; i < 2; i++) {
			server.tryEmitNext(autoAssign(new UUID(0, 300 + i)));
			next(Ready.class);
		}

		server.tryEmitNext(autoAssign(new UUID(0, 302)));
		assertThat(next(End.class).reason()).startsWith("over the client's auto-join share");
		// an entry made by hand uses what the share leaves
		server.tryEmitNext(new Assign(new UUID(0, 303), Color.WHITE, "fake", Notation.START_FEN,
				new TimeControl(60_000, 0), "x"));
		next(Ready.class);
	}

	@Test
	void playsAnAssignedSeatWithTypedCommandsAndQuitsAfterTheEnd() {
		Path log = directory.resolve("received");
		Path pids = directory.resolve("pids");
		play(FakeEngines.engine("fake", Map.of("Hash", "32"), "--log", log.toString(), "--pid-file", pids.toString()));

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		assertThat(next()).isEqualTo(new Ready(GAME, Color.WHITE));
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 59_000, 1_000, 1_000));
		BestMove first = next(BestMove.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(first.move(), "e7e5"), 58_000, 57_000, 1_000, 1_000));
		next(BestMove.class);
		server.tryEmitNext(new End(GAME, Color.WHITE, Result.DRAW, Termination.NORMAL, "stalemate"));

		await().atMost(WAIT).until(() -> FakeEngines.received(log).contains("quit"));
		assertThat(FakeEngines.received(log)).containsSubsequence("uci", "setoption name Hash value 32", "isready",
				"ucinewgame", "isready", "position startpos", "go wtime 60000 btime 59000 winc 1000 binc 1000",
				"position startpos moves " + first.move() + " e7e5", "go wtime 58000 btime 57000 winc 1000 binc 1000",
				"quit");
		assertThat(first.engineTimeMs()).isNotNegative();
		assertThat(FakeEngines.pids(pids)).hasSize(1);
	}

	@Test
	void keepsTheEngineWhenTheServerAssignsTheSeatAgainAndAnswersARepeatedGoWithTheSameMove() {
		Path log = directory.resolve("received");
		Path pids = directory.resolve("pids");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--pid-file", pids.toString()));
		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 59_000, 1_000, 1_000));
		BestMove first = next(BestMove.class);

		// The connection was lost and the client signed in again: the server assigns the seat and asks again.
		signIns.tryEmitNext(1L);
		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		assertThat(next()).isEqualTo(new Ready(GAME, Color.WHITE));
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 59_000, 59_000, 1_000, 1_000));

		assertThat(next(BestMove.class)).isEqualTo(first);
		assertThat(FakeEngines.pids(pids)).hasSize(1);
		assertThat(FakeEngines.received(log)).filteredOn(line -> line.startsWith("go ")).hasSize(1);
		assertThat(poll(Duration.ofSeconds(3))).as("assigned again: the seat stays").isNull();
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(first.move(), "e7e5"), 58_000, 57_000, 1_000, 1_000));
		assertThat(next(BestMove.class)).isNotEqualTo(first);
	}

	@Test
	void aSeatThatIsNotAssignedAgainAfterASignInEnds() {
		Path pids = directory.resolve("pids");
		play(FakeEngines.engine("fake", "--pid-file", pids.toString()));
		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);

		signIns.tryEmitNext(1L);

		assertThat(next(End.class).reason()).contains("did not assign the seat again");
		long pid = FakeEngines.pids(pids).getFirst();
		await().atMost(WAIT).until(() -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false) == false);
	}

	@Test
	void runsOneProcessPerSeatAndStartsFromTheAssignedPosition() {
		Path log = directory.resolve("received");
		Path pids = directory.resolve("pids");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--pid-file", pids.toString()));
		String fen = "k7/8/8/8/8/8/1p6/7K b - - 0 40";

		server.tryEmitNext(assign(Color.WHITE, fen));
		server.tryEmitNext(assign(Color.BLACK, fen));
		next(Ready.class);
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.BLACK, List.of(), 1_000, 1_000, 0, 0));
		next(BestMove.class);

		assertThat(FakeEngines.pids(pids)).hasSize(2).doesNotHaveDuplicates();
		assertThat(FakeEngines.received(log)).contains("position fen " + fen);
	}

	@Test
	void playsTwoEnginesOfTheClientAgainstEachOther() {
		Path pids = directory.resolve("pids");
		play(limits(2, 1), FakeEngines.engine("fake", "--pid-file", pids.toString()),
				FakeEngines.engine("other", "--pid-file", pids.toString()));

		server.tryEmitNext(new Assign(GAME, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		server.tryEmitNext(new Assign(GAME, Color.BLACK, "other", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		next(Ready.class);
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 1_000, 1_000, 0, 0));
		BestMove white = next(BestMove.class);
		server.tryEmitNext(new Go(GAME, Color.BLACK, List.of(white.move()), 1_000, 1_000, 0, 0));

		assertThat(next(BestMove.class).color()).isEqualTo(Color.BLACK);
		assertThat(FakeEngines.pids(pids)).hasSize(2).doesNotHaveDuplicates();
	}

	@Test
	void answersAnAssignBeyondTheLimitsOrForAnEngineItDoesNotAnnounceWithEnd() {
		UUID third = UUID.fromString("00000000-0000-0000-0000-000000000013");
		play(limits(2, 1), FakeEngines.engine("fake"), FakeEngines.engine("other"));

		server.tryEmitNext(new Assign(GAME, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		next(Ready.class);
		// a second game against another client would make two engines busy at once
		server.tryEmitNext(new Assign(OTHER, Color.BLACK, "other", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		assertThat(next(End.class)).satisfies(end -> {
			assertThat(end.gameId()).isEqualTo(OTHER);
			assertThat(end.reason()).contains("over the client's limits");
		});
		// both seats of the first game with pondering: two busy engines
		server.tryEmitNext(tournamentAssign(GAME, Color.BLACK, 1, true));
		assertThat(next(End.class).reason()).contains("over the client's limits");
		server.tryEmitNext(new Assign(third, Color.WHITE, "komodo", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		assertThat(next(End.class).reason()).contains("does not announce komodo");

		// the game's end gives the seat back at once
		server.tryEmitNext(new End(GAME, Color.WHITE, Result.DRAW, Termination.NORMAL, "agreed"));
		server.tryEmitNext(new Assign(third, Color.BLACK, "other", Notation.START_FEN, new TimeControl(60_000, 0), "x"));
		assertThat(next(Ready.class).gameId()).isEqualTo(third);
	}

	@Test
	void sendsInfoAtMostOncePerInterval() {
		play(FakeEngines.engine("fake", "--slow", "1000", "--infos", "50"));

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of("e2e4", "e7e5"), 60_000, 60_000, 0, 0));
		next(BestMove.class);

		List<Info> infos = all.stream().filter(Info.class::isInstance).map(Info.class::cast).toList();
		assertThat(infos).hasSizeBetween(5, 12).allSatisfy(info -> assertThat(info.ply()).isEqualTo(2));
		// the newest line held back when the search ends is still sent: the fake engine's last before bestmove
		assertThat(infos.getLast().pv()).isEmpty();
		assertThat(infos.subList(0, infos.size() - 1))
			.allSatisfy(info -> assertThat(info.pv()).containsExactly("e2e4", "e7e5"));
	}

	@Test
	void sendsTheNewestInfoOfASearchShorterThanTheIntervalBeforeItsBestMove() {
		play(FakeEngines.engine("fake", "--infos", "3"));

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of("e2e4", "e7e5"), 60_000, 60_000, 0, 0));
		Info info = next(Info.class);
		next(BestMove.class);

		// the fake engine's last line before bestmove, whose pv "x" is dropped
		assertThat(info.ply()).isEqualTo(2);
		assertThat(info.depth()).isEqualTo(1);
		assertThat(info.pv()).isEmpty();
	}

	@Test
	void throttlesEachLineOfTheMultiPvOnItsOwn() {
		play(FakeEngines.engine("fake", "--slow", "1000", "--infos", "50"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 3, false));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		next(BestMove.class);

		List<Info> infos = all.stream().filter(Info.class::isInstance).map(Info.class::cast).toList();
		for (int line = 1; line <= 3; line++) {
			int rank = line;
			// the fake engine's last line before bestmove has no multipv, which means the first line
			assertThat(infos).as("line %d", rank)
				.filteredOn(info -> (info.multiPv() == null ? 1 : info.multiPv()) == rank)
				.hasSizeBetween(5, 12);
		}
		assertThat(infos).allMatch(info -> info.multiPv() == null || info.multiPv() <= 3);
	}

	@Test
	void stopsTheSearchAndDropsItsBestMove() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--slow", "1500"));

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		server.tryEmitNext(new Stop(GAME, Color.WHITE));

		await().atMost(WAIT).until(() -> FakeEngines.received(log).contains("stop"));
		assertThat(poll(Duration.ofSeconds(2))).isNull();
	}

	@Test
	void theNextSearchIsAnsweredByItsOwnBestMove() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--slow", "1500"));

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		server.tryEmitNext(new Stop(GAME, Color.WHITE));
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of("e2e4", "e7e5"), 59_000, 60_000, 0, 0));

		BestMove move = next(BestMove.class);
		assertThat(move.engineTimeMs()).isGreaterThanOrEqualTo(1_000);
		assertThat(FakeEngines.received(log)).containsSubsequence("go wtime 60000 btime 60000 winc 0 binc 0", "stop",
				"position startpos moves e2e4 e7e5", "go wtime 59000 btime 60000 winc 0 binc 0");
		assertThat(all).filteredOn(BestMove.class::isInstance).hasSize(1);
	}

	@Test
	void anEngineThatIgnoresStopEndsTheSeat() {
		play(FakeEngines.engine("fake", "--late-after", "0"));

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		server.tryEmitNext(new Stop(GAME, Color.WHITE));

		assertThat(next(End.class).reason()).contains("did not answer bestmove after stop");
	}

	@Test
	void anEndDuringTheSearchStopsItAndQuitsAtOnce() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--slow", "20000", "--infos", "200"));

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		next(Info.class);
		server.tryEmitNext(new End(GAME, Color.WHITE, Result.BLACK_WINS, Termination.ABANDONED, "white left"));

		await().atMost(Duration.ofSeconds(10)).until(() -> FakeEngines.received(log).contains("quit"));
		assertThat(FakeEngines.received(log)).containsSubsequence("go wtime 60000 btime 60000 winc 0 binc 0", "stop", "quit");
		assertThat(poll(Duration.ofSeconds(1))).isNull();
		assertThat(all).noneMatch(BestMove.class::isInstance);
	}

	@Test
	void refusesWhatItCannotSendToAnEngine() {
		Path pids = directory.resolve("pids");
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--pid-file", pids.toString(), "--log", log.toString()));
		UUID other = UUID.randomUUID();

		server.tryEmitNext(new Assign(other, Color.WHITE, "stockfish", Notation.START_FEN, new TimeControl(1_000, 0), "x"));
		assertThat(next(End.class).reason()).contains("does not announce stockfish");
		server.tryEmitNext(new Assign(other, Color.BLACK, "fake", "8/8/8 w - - 0 1", new TimeControl(1_000, 0), "x"));
		assertThat(next(End.class).reason()).contains("not a FEN");
		assertThat(FakeEngines.pids(pids)).isEmpty();

		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of("e2e4\nquit"), 1_000, 1_000, 0, 0));
		assertThat(next(End.class).reason()).contains("not UCI notation");
		assertThat(FakeEngines.received(log)).noneMatch(line -> line.startsWith("position"));
	}

	@Test
	void reportsAnEngineThatExitsDuringTheGame() {
		play(FakeEngines.engine("fake", "--exit-after", "0"));

		server.tryEmitNext(assign(Color.BLACK, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.BLACK, List.of("e2e4"), 1_000, 1_000, 0, 0));

		assertThat(next(End.class).reason()).contains("exited");
	}

	@Test
	void setsMultiPvAndPonderFromTheAssign() {
		Path log = directory.resolve("received");
		// two games at once, which the default limits would not allow
		play(limits(2, 2), FakeEngines.engine("fake", Map.of("multipv", "2", "Hash", "32"), "--log", log.toString()));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 3, true));
		next(Ready.class);
		server.tryEmitNext(tournamentAssign(OTHER, Color.BLACK, 1, false));
		next(Ready.class);

		assertThat(FakeEngines.received(log)).containsSubsequence("setoption name MultiPV value 3",
				"setoption name Ponder value true", "isready");
		assertThat(FakeEngines.received(log)).containsSubsequence("setoption name MultiPV value 1",
				"setoption name Ponder value false", "isready");
		assertThat(FakeEngines.received(log)).noneMatch(line -> line.contains("value 2"));
		assertThat(FakeEngines.received(log)).contains("setoption name UCI_ShowWDL value true");
		// standard games switch Chess960 off, since an engine may have played a Chess960 game before
		assertThat(FakeEngines.received(log)).contains("setoption name UCI_Chess960 value false");
		assertThat(FakeEngines.received(log)).doesNotContain("setoption name UCI_Chess960 value true");
	}

	@Test
	void playsChess960WithItsOptionOnAndAlwaysFromAFen() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", Map.of("UCI_Chess960", "false"), "--log", log.toString()));

		// Chess960 #518 is the standard arrangement, which a standard game would send as startpos
		server.tryEmitNext(chess960Assign(GAME, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 1_000, 1_000));
		next(BestMove.class);

		// and with castling rights as rook files (Shredder-FEN), which pawnocchio 2.0.1 needs to stay in Chess960
		assertThat(FakeEngines.received(log)).containsSubsequence("setoption name UCI_Chess960 value true", "isready",
				"position fen rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w HAha - 0 1");
		assertThat(FakeEngines.received(log)).noneMatch(line -> line.startsWith("position startpos"));
		assertThat(FakeEngines.received(log)).doesNotContain("setoption name UCI_Chess960 value false");
	}

	@Test
	void acceptsChess960CastlingRightsOnlyInAChess960Game() {
		play(limits(2, 2), FakeEngines.engine("fake"));
		String shredder = "qnrbbnkr/pppppppp/8/8/8/8/PPPPPPPP/QNRBBNKR w HChc - 0 1";

		server.tryEmitNext(new Assign(GAME, Color.WHITE, "fake", shredder, new TimeControl(60_000, 1_000), "x"));
		assertThat(next(End.class).reason()).contains("not a FEN");
		server.tryEmitNext(chess960Assign(OTHER, shredder));
		assertThat(next(Ready.class).gameId()).isEqualTo(OTHER);
	}

	@Test
	void endsAChess960SeatOfAnEngineWithoutTheOption() {
		play(FakeEngines.engine("fake", "--without", "UCI_Chess960"));

		server.tryEmitNext(chess960Assign(GAME, Notation.START_FEN));

		assertThat(next(End.class).reason()).contains("cannot play Chess960");
	}

	@Test
	void endsASeatThatNeedsAnOptionTheEngineLacks() {
		play(FakeEngines.engine("fake", "--without", "MultiPV"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 2, false));
		assertThat(next(End.class).reason()).contains("cannot search 2 lines");
		server.tryEmitNext(tournamentAssign(OTHER, Color.WHITE, 1, true));
		assertThat(next(Ready.class).gameId()).isEqualTo(OTHER);
	}

	@Test
	void endsASeatThatShouldPonderWithoutAPonderOption() {
		play(FakeEngines.engine("fake", "--without", "Ponder"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, true));

		assertThat(next(End.class).reason()).contains("cannot ponder");
	}

	@Test
	void refusesMoreLinesThanATournamentAllows() {
		play(FakeEngines.engine("fake"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 9, false));

		assertThat(next(End.class).reason()).contains("9 lines");
	}

	@Test
	void pondersOnTheExpectedReplyAndPlaysOnAfterPonderhit() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--ponder", "--slow", "300"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, true));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 59_000, 1_000, 2_000));
		BestMove first = next(BestMove.class);
		assertThat(first.ponder()).isNotNull();
		Info pondering = next(Info.class);
		assertThat(pondering.pondering()).isTrue();
		assertThat(pondering.ply()).isEqualTo(2);
		assertThat(FakeEngines.received(log)).containsSubsequence("go wtime 60000 btime 59000 winc 1000 binc 2000",
				"position startpos moves " + first.move() + " " + first.ponder(),
				"go ponder wtime " + (61_000 - first.engineTimeMs()) + " btime 59000 winc 1000 binc 2000");

		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(first.move(), first.ponder()), 60_500, 58_000, 1_000, 2_000));
		BestMove second = next(BestMove.class);

		assertThat(second.engineTimeMs()).isGreaterThanOrEqualTo(300);
		List<String> received = FakeEngines.received(log);
		List<String> afterHit = received.subList(received.indexOf("ponderhit"), received.size());
		assertThat(afterHit).noneMatch(line -> line.startsWith("position") || line.startsWith("go wtime"));
		List<Info> afterFirst = all.subList(all.indexOf(first), all.indexOf(second)).stream()
			.filter(Info.class::isInstance)
			.map(Info.class::cast)
			.toList();
		assertThat(afterFirst).isNotEmpty().allSatisfy(info -> assertThat(info.ply()).isEqualTo(2));
		// the newest analysis while pondering is sent again as the analysis of the search after ponderhit
		Info carried = afterFirst.stream().filter(info -> !info.pondering()).findFirst().orElseThrow();
		Info lastPondering = afterFirst.subList(0, afterFirst.indexOf(carried)).getLast();
		assertThat(carried.depth()).isGreaterThanOrEqualTo(lastPondering.depth());
	}

	@Test
	void stopsPonderingOnAnotherMoveAndDropsItsBestMove() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--ponder"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, true));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		BestMove first = next(BestMove.class);
		next(Info.class);
		String other = otherReply(first.move(), first.ponder());

		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(first.move(), other), 59_000, 59_000, 0, 0));
		BestMove second = next(BestMove.class);

		assertThat(FakeEngines.received(log)).containsSubsequence(
				"go ponder wtime " + (60_000 - first.engineTimeMs()) + " btime 60000 winc 0 binc 0", "stop",
				"position startpos moves " + first.move() + " " + other,
				"go wtime 59000 btime 59000 winc 0 binc 0");
		assertThat(FakeEngines.received(log)).doesNotContain("ponderhit");
		assertThat(all).filteredOn(BestMove.class::isInstance).containsExactly(first, second);
	}

	@Test
	void aStopWhilePonderingStopsItAndDropsItsBestMove() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--ponder"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, true));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		next(BestMove.class);
		next(Info.class);
		server.tryEmitNext(new Stop(GAME, Color.WHITE));

		await().atMost(WAIT).until(() -> FakeEngines.received(log).contains("stop"));
		sent.clear();
		assertThat(poll(Duration.ofMillis(500))).isNull();
		assertThat(all).filteredOn(BestMove.class::isInstance).hasSize(1);
	}

	@Test
	void anEndWhilePonderingStopsItAndQuits() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--ponder"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, true));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		BestMove move = next(BestMove.class);
		next(Info.class);
		server.tryEmitNext(new End(GAME, Color.WHITE, null, Termination.ABORTED, "cancelled"));

		await().atMost(WAIT).until(() -> FakeEngines.received(log).contains("quit"));
		assertThat(FakeEngines.received(log)).containsSubsequence(
				"go ponder wtime " + (60_000 - move.engineTimeMs()) + " btime 60000 winc 0 binc 0", "stop", "quit");
		assertThat(all).filteredOn(BestMove.class::isInstance).hasSize(1);
	}

	@Test
	void aHoldStopsPonderingAndKeepsTheEngineAcrossASignInWithoutTheReassignTimeout() {
		Path log = directory.resolve("received");
		Path pids = directory.resolve("pids");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--pid-file", pids.toString(), "--ponder"));
		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, true));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		BestMove move = next(BestMove.class);
		next(Info.class);

		server.tryEmitNext(new Hold(GAME, Color.WHITE));

		await().atMost(WAIT).until(() -> FakeEngines.received(log).contains("stop"));
		await().atMost(WAIT).until(() -> games.held(GAME, Color.WHITE));
		// the connection is lost and comes back; the server restarts and takes longer than the reassign timeout
		signIns.tryEmitNext(1L);
		sent.clear();
		assertThat(poll(Duration.ofSeconds(4))).as("held: no end after the reassign timeout").isNull();
		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, true));
		assertThat(next()).isEqualTo(new Ready(GAME, Color.WHITE));
		server.tryEmitNext(new Hold(GAME, Color.WHITE));
		// resumed: the same process searches the next position
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(move.move(), "e7e5"), 59_000, 60_000, 0, 0));
		assertThat(next(BestMove.class)).isNotEqualTo(move);
		assertThat(games.held(GAME, Color.WHITE)).isFalse();
		assertThat(FakeEngines.pids(pids)).hasSize(1);
		assertThat(all).filteredOn(End.class::isInstance).isEmpty();
	}

	/** F53: the server ended the held game while the client was away, so it does not assign the seat again. */
	@Test
	void aHeldSeatThatIsNotAssignedAgainEndsAfterItsLongerTimeout() {
		play(FakeEngines.engine("fake"));
		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		server.tryEmitNext(new Hold(GAME, Color.WHITE));
		await().atMost(WAIT).until(() -> games.held(GAME, Color.WHITE));
		assertThat(games.holding().blockFirst(WAIT)).isTrue();

		signIns.tryEmitNext(1L);

		assertThat(poll(Duration.ofSeconds(4))).isNull();
		assertThat(next(End.class).reason()).contains("did not assign the seat again within 6 s");
		await().atMost(WAIT).until(() -> Boolean.FALSE.equals(games.holding().blockFirst(WAIT)));
	}

	@Test
	void aHeldSeatReleasedByItsOwnerEndsAndItsEngineQuits() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString()));
		server.tryEmitNext(assign(Color.WHITE, Notation.START_FEN));
		next(Ready.class);
		assertThat(games.release(GAME, Color.WHITE, "released")).as("not held yet").isFalse();
		server.tryEmitNext(new Hold(GAME, Color.WHITE));
		await().atMost(WAIT).until(() -> games.held(GAME, Color.WHITE));

		assertThat(games.release(GAME, Color.WHITE, "released by the client's owner")).isTrue();

		assertThat(next(End.class)).isEqualTo(new End(GAME, Color.WHITE, null, null, "released by the client's owner"));
		await().atMost(WAIT).until(() -> !games.held(GAME, Color.WHITE));
	}

	@Test
	void doesNotPonderWhenTheTournamentDoesNot() {
		Path log = directory.resolve("received");
		play(FakeEngines.engine("fake", "--log", log.toString(), "--ponder"));

		server.tryEmitNext(tournamentAssign(GAME, Color.WHITE, 1, false));
		next(Ready.class);
		server.tryEmitNext(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 0, 0));
		BestMove move = next(BestMove.class);

		assertThat(move.ponder()).isNull();
		assertThat(poll(Duration.ofMillis(500))).isNull();
		assertThat(FakeEngines.received(log)).noneMatch(line -> line.startsWith("go ponder"));
	}

	@Test
	void keepsReadingTheServerAcrossManySeatsThatEndWhileOthersPlay() {
		// 15 seats at a time, each ending with its end as the seats of Games do: before the fix, groupBy stopped
		// requesting after a few hundred seats, and the client read no message of the server any more (2026-12-14)
		Sinks.Many<SeatMessage> messages = Sinks.many().unicast().onBackpressureBuffer();
		List<SeatMessage> read = new CopyOnWriteArrayList<>();
		Disposable reading = Games.bySeat(messages.asFlux()
			.doOnNext(read::add))
			.flatMap(seat -> seat.switchOnFirst((first, rest) -> rest.skip(1).takeUntil(End.class::isInstance)),
					Integer.MAX_VALUE)
			.subscribe();
		try {
			Random random = new Random(1);
			UUID[] games = new UUID[15];
			int[] moves = new int[games.length];
			int next = 0;
			for (int i = 0; i < games.length; i++) {
				games[i] = new UUID(1, next++);
			}
			int written = 0;
			while (next < 3_000) {
				int s = random.nextInt(games.length);
				UUID game = games[s];
				SeatMessage message = moves[s] == 0
						? new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(60_000, 0), "x")
						: moves[s] < 40 ? new Go(game, Color.WHITE, List.of(), 60_000, 60_000, 0, 0)
								: new End(game, Color.WHITE, Result.DRAW, Termination.NORMAL, "stalemate");
				messages.tryEmitNext(message);
				written++;
				if (++moves[s] > 40) {
					games[s] = new UUID(1, next++);
					moves[s] = 0;
				}
			}
			assertThat(read.size()).as("messages read").isEqualTo(written);
		}
		finally {
			reading.dispose();
		}
	}

	private void play(EngineProperties.Engine engine) {
		play(limits(2, 1), engine);
	}

	/** Limits as F09's loaded and busy engines were, for engines of {@link #FOOTPRINT}. */
	private static Limits limits(int loaded, int busy) {
		return new Limits(busy, loaded * FOOTPRINT.memoryMb(), 100);
	}

	private void play(Limits limits, EngineProperties.Engine... engines) {
		List<String> names = java.util.Arrays.stream(engines).map(EngineProperties.Engine::name).toList();
		games = games(limits, engines);
		playing = games.play(() -> names, server.asFlux(), signIns.asFlux()).subscribe(message -> {
			all.add(message);
			sent.add(message);
		});
	}

	private Games games(EngineProperties.Engine... configured) {
		return games(limits(2, 1), configured);
	}

	private Games games(Limits limits, EngineProperties.Engine... configured) {
		var engines = new EngineProperties(List.of(configured), FakeEngines.LIMITS);
		MachineLimits machineLimits = new MachineLimits() {

			@Override
			public Limits limits() {
				return limits;
			}

			@Override
			public Optional<Footprint> footprint(String engine) {
				return Optional.of(FOOTPRINT);
			}
		};
		return new Games(new EngineLauncher(runner, () -> engines), () -> engines, machineLimits,
				new PlayProperties(Duration.ofMillis(100), Duration.ofSeconds(2), Duration.ofSeconds(6)), local);
	}

	private static Assign assign(Color color, String fen) {
		return new Assign(GAME, color, "fake", fen, new TimeControl(60_000, 1_000), "other (box)");
	}

	private static Assign tournamentAssign(UUID game, Color color, int multiPv, boolean ponder) {
		return new Assign(game, color, "fake", Notation.START_FEN, new TimeControl(60_000, 1_000), "other (box)",
				multiPv, ponder, "Test cup", "1.1.1");
	}

	private static Assign autoAssign(UUID game) {
		return new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(60_000, 0), "x", 1, false,
				"Auto cup", "1.1", null, null, null, true);
	}

	private static Assign chess960Assign(UUID game, String fen) {
		return new Assign(game, Color.WHITE, "fake", fen, new TimeControl(60_000, 1_000), "other (box)", 1, false,
				"Fischer cup", "1.1.1", null, null, Variant.CHESS960);
	}

	/** A legal reply to the move other than the expected one. */
	private static String otherReply(String move, String expected) {
		Board board = new Board();
		board.doMove(new Move(move, board.getSideToMove()));
		return board.legalMoves().stream().map(Move::toString).filter(reply -> !reply.equals(expected)).findFirst()
			.orElseThrow();
	}

	private SeatMessage next() {
		SeatMessage message = poll(WAIT);
		assertThat(message).as("a message within %s", WAIT).isNotNull();
		return message;
	}

	private <T extends SeatMessage> T next(Class<T> type) {
		while (true) {
			SeatMessage message = next();
			if (type.isInstance(message)) {
				return type.cast(message);
			}
		}
	}

	private SeatMessage poll(Duration timeout) {
		try {
			return sent.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}
}
