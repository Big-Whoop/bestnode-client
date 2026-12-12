package ch.fahsel.bestnode.client.selfplay;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.engine.Fen;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class PgnTests {

	private static final ZonedDateTime STARTED = ZonedDateTime.of(2026, 12, 12, 9, 5, 7, 0, ZoneOffset.UTC);

	@Test
	void writesTheTagsAndTheMoves() {
		GameRecord game = new GameRecord("stockfish", "my \"engine\"", "Stockfish 17", "Mine 1.0", STARTED,
				Duration.ofSeconds(60), Duration.ofSeconds(1), Fen.START, PositionTests.moves("f2f3", "e7e5", "g2g4", "d8h4"),
				List.of("f3", "e5", "g4", "Qh4#"), Outcome.win(Color.BLACK, Termination.NORMAL, "checkmate"));

		assertThat(Pgn.text(game, "ryzen")).isEqualTo("""
				[Event "BestNode self-play"]
				[Site "ryzen"]
				[Date "2026.12.12"]
				[Round "-"]
				[White "stockfish"]
				[Black "my \\"engine\\""]
				[Result "0-1"]
				[TimeControl "60+1"]
				[Termination "normal"]
				[WhiteEngine "Stockfish 17"]
				[BlackEngine "Mine 1.0"]

				1. f3 e5 2. g4 Qh4# 0-1
				""");
		assertThat(Pgn.fileName(game)).isEqualTo("20261212-090507-stockfish-vs-my__engine_.pgn");
	}

	@Test
	void aGameFromASetUpPositionWithBlackToMove() {
		Fen start = new Fen("4k3/8/8/8/8/8/3r4/4K3 b - - 0 41");
		GameRecord game = new GameRecord("a", "b", "A", "B", STARTED, Duration.ofMillis(1500), Duration.ZERO, start,
				PositionTests.moves("d2d1", "e1d1"), List.of("Rd1+", "Kxd1"),
				Outcome.draw("insufficient material"));

		assertThat(Pgn.text(game, "?")).contains("[TimeControl \"1.5+0\"]", "[SetUp \"1\"]",
				"[FEN \"4k3/8/8/8/8/8/3r4/4K3 b - - 0 41\"]", "\n\n41... Rd1+ 42. Kxd1 1/2-1/2\n");
	}

	@Test
	void wrapsLongMovetext() {
		List<String> san = java.util.Collections.nCopies(60, "Nf3");
		GameRecord game = new GameRecord("a", "b", "A", "B", STARTED, Duration.ofSeconds(60), Duration.ZERO, Fen.START,
				List.of(), san, Outcome.draw("test"));

		String movetext = Pgn.text(game, "?").split("\n\n", 2)[1];

		assertThat(movetext.lines()).hasSizeGreaterThan(1).allMatch(line -> line.length() <= 80);
	}
}
