package ch.fahsel.bestnode.client.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UciCommandsTests {

	private final EngineInfo engine = new EngineInfo("Fake", "tests",
			List.of(new UciOption.Spin("Hash", 16, 1, 1024), new UciOption.Check("Ponder", false),
					new UciOption.Combo("Style", "Normal", List.of("Solid", "Normal", "Risky")),
					new UciOption.Text("SyzygyPath", ""), new UciOption.Button("Clear Hash"),
					new UciOption.Spin("Skill Level", 20, 0, 20)));

	@Test
	void setsReportedOptionsUnderTheirReportedNames() {
		Map<String, String> wanted = new LinkedHashMap<>();
		wanted.put("hash", "64");
		wanted.put("Ponder", "TRUE");
		wanted.put("style", "risky");
		wanted.put("SyzygyPath", "/tb/a b");
		wanted.put("Skill Level", "3");
		wanted.put("syzygypath", "");

		assertThat(UciCommands.setOptions(engine, wanted)).containsExactly("setoption name Hash value 64",
				"setoption name Ponder value true", "setoption name Style value Risky",
				"setoption name SyzygyPath value /tb/a b", "setoption name Skill Level value 3",
				"setoption name SyzygyPath value <empty>");
	}

	@Test
	void rejectsWhatTheEngineDoesNotTake() {
		assertThatThrownBy(() -> UciCommands.setOptions(engine, Map.of("Threads", "2")))
			.hasMessageContaining("no option Threads");
		assertThatThrownBy(() -> UciCommands.setOptions(engine, Map.of("Hash", "2048")))
			.hasMessageContaining("Hash takes 1 to 1024");
		assertThatThrownBy(() -> UciCommands.setOptions(engine, Map.of("Hash", "lots")))
			.hasMessageContaining("whole number");
		assertThatThrownBy(() -> UciCommands.setOptions(engine, Map.of("Ponder", "yes")))
			.hasMessageContaining("true or false");
		assertThatThrownBy(() -> UciCommands.setOptions(engine, Map.of("Style", "Wild")))
			.hasMessageContaining("Style takes one of");
		assertThatThrownBy(() -> UciCommands.setOptions(engine, Map.of("SyzygyPath", "/tb\nquit")))
			.hasMessageContaining("line break");
		assertThatThrownBy(() -> UciCommands.setOptions(engine, Map.of("Clear Hash", "true")))
			.hasMessageContaining("button");
	}

	@Test
	void buildsPositionsFromTypedValues() {
		assertThat(UciCommands.position(Fen.START, List.of())).isEqualTo("position startpos");
		assertThat(UciCommands.position(Fen.START, List.of(new UciMove("e2e4"), new UciMove("e7e5"))))
			.isEqualTo("position startpos moves e2e4 e7e5");
		assertThat(UciCommands.position(new Fen("4k3/P7/8/8/8/8/8/4K3 w - - 0 1"), List.of(new UciMove("a7a8q"))))
			.isEqualTo("position fen 4k3/P7/8/8/8/8/8/4K3 w - - 0 1 moves a7a8q");
	}

	@Test
	void rejectsFensWithWrongSyntax() {
		assertThat(new Fen("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1").isStart()).isFalse();
		for (String wrong : List.of("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP w KQkq - 0 1",
				"rnbqkbnr/pppppppp/9/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQQBNR w KQkq - 0 1",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR x KQkq - 0 1",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQxq - 0 1",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq e4 0 1",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 0",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1\nquit",
				"rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1 moves e2e4")) {
			assertThatThrownBy(() -> new Fen(wrong)).as(wrong).isInstanceOf(IllegalArgumentException.class);
		}
	}

	@Test
	void sendsChess960PositionsAlwaysAsAFenWithTheirRookFiles() {
		Fen arranged = new Fen(Fen.START.value(), true);
		assertThat(arranged.isStart()).isFalse();
		assertThat(UciCommands.position(arranged, List.of(new UciMove("e1h1"))))
			.isEqualTo("position fen rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w HAha - 0 1 moves e1h1");
		for (String castling : List.of("HAha", "Bb", "KQkq", "-", "Ah", "K")) {
			String fen = "qnrbbnkr/pppppppp/8/8/8/8/PPPPPPPP/QNRBBNKR w " + castling + " - 0 1";
			assertThat(new Fen(fen, true).value()).isEqualTo(fen);
			if (!castling.equals("KQkq") && !castling.equals("-") && !castling.equals("K")) {
				assertThatThrownBy(() -> new Fen(fen)).as(castling).isInstanceOf(IllegalArgumentException.class);
			}
		}
		for (String castling : List.of("HAhaB", "aH", "Ii", "")) {
			String fen = "qnrbbnkr/pppppppp/8/8/8/8/PPPPPPPP/QNRBBNKR w " + castling + " - 0 1";
			assertThatThrownBy(() -> new Fen(fen, true)).as(castling).isInstanceOf(IllegalArgumentException.class);
		}
	}

	@Test
	void sendsChess960CastlingRightsAsRookFiles() {
		// X-FEN in, Shredder-FEN out: the outermost rook on each side of the king; files stay files.
		Map<String, String> sent = Map.of(
				"qnrbbnkr/pppppppp/8/8/8/8/PPPPPPPP/QNRBBNKR w KQkq - 0 1",
				"qnrbbnkr/pppppppp/8/8/8/8/PPPPPPPP/QNRBBNKR w HChc - 0 1",
				"3k4/8/8/8/7q/8/8/R1K1R3 w KQ - 0 1", "3k4/8/8/8/7q/8/8/R1K1R3 w EA - 0 1",
				"rk2r3/8/8/8/8/8/8/RK1R3R b Kkq - 3 20", "rk2r3/8/8/8/8/8/8/RK1R3R b Hea - 3 20",
				"r3k1r1/8/8/8/8/8/8/R3K2R w Bq - 0 1", "r3k1r1/8/8/8/8/8/8/R3K2R w Ba - 0 1",
				"4k3/8/8/8/8/8/8/RR2K3 w Q - 0 1", "4k3/8/8/8/8/8/8/RR2K3 w A - 0 1",
				// no rook on that side: the right stays as it came
				"4k3/8/8/8/8/8/8/4K2R w KQ - 0 1", "4k3/8/8/8/8/8/8/4K2R w HQ - 0 1",
				"4k3/8/8/8/8/8/8/4K3 w - - 0 1", "4k3/8/8/8/8/8/8/4K3 w - - 0 1");
		sent.forEach((xFen, shredder) -> assertThat(UciCommands.position(new Fen(xFen, true), List.of()))
			.as(xFen)
			.isEqualTo("position fen " + shredder));
		String standard = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1";
		assertThat(UciCommands.position(new Fen(standard), List.of())).isEqualTo("position fen " + standard);
	}

	@Test
	void rejectsMovesNotInUciNotation() {
		for (String wrong : List.of("e4", "Nf3", "e2e4 quit", "e7e8k", "i2i4", "e2e9", "0000", "(none)", "")) {
			assertThatThrownBy(() -> new UciMove(wrong)).as(wrong).isInstanceOf(IllegalArgumentException.class);
			assertThat(UciMove.parse(wrong)).as(wrong).isEmpty();
		}
		assertThat(UciMove.parse("e7e8n")).contains(new UciMove("e7e8n"));
	}

	@Test
	void sendsTheClocksInMilliseconds() {
		assertThat(UciCommands.go(Duration.ofSeconds(59).plusMillis(250), Duration.ofSeconds(60), Duration.ofSeconds(1),
				Duration.ofMillis(500))).isEqualTo("go wtime 59250 btime 60000 winc 1000 binc 500");
		assertThat(UciCommands.go(Duration.ofMillis(-5), Duration.ZERO, Duration.ZERO, Duration.ZERO))
			.isEqualTo("go wtime 0 btime 0 winc 0 binc 0");
	}

	@Test
	void pondersWithTheSameClocks() {
		assertThat(UciCommands.goPonder(Duration.ofSeconds(61), Duration.ofSeconds(59), Duration.ofSeconds(1),
				Duration.ofMillis(-1))).isEqualTo("go ponder wtime 61000 btime 59000 winc 1000 binc 0");
	}

	@Test
	void sendsMovesToTheControlAndATimePerMove() {
		assertThat(UciCommands.go(Duration.ofSeconds(300), Duration.ofSeconds(290), Duration.ZERO, Duration.ZERO, 12, null))
			.isEqualTo("go wtime 300000 btime 290000 winc 0 binc 0 movestogo 12");
		assertThat(UciCommands.go(Duration.ofSeconds(60), Duration.ofSeconds(60), Duration.ofSeconds(1),
				Duration.ofSeconds(1), null, null))
			.isEqualTo("go wtime 60000 btime 60000 winc 1000 binc 1000");
		assertThat(UciCommands.go(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO, Duration.ZERO, null,
				Duration.ofSeconds(5)))
			.isEqualTo("go movetime 5000");
		assertThat(UciCommands.goPonder(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO, Duration.ZERO, null,
				Duration.ofMillis(2500)))
			.isEqualTo("go ponder movetime 2500");
		assertThat(UciCommands.goPonder(Duration.ofSeconds(9), Duration.ofSeconds(8), Duration.ZERO, Duration.ZERO, 3,
				null))
			.isEqualTo("go ponder wtime 9000 btime 8000 winc 0 binc 0 movestogo 3");
	}
}
