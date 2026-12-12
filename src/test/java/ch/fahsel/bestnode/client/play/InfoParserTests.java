package ch.fahsel.bestnode.client.play;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Info;
import ch.fahsel.bestnode.protocol.Score;
import ch.fahsel.bestnode.protocol.Wdl;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InfoParserTests {

	private static final UUID GAME = UUID.fromString("00000000-0000-0000-0000-000000000007");

	@Test
	void readsAStockfishLine() {
		String line = "info depth 24 seldepth 31 multipv 2 score cp -18 upperbound nodes 1849264 nps 1201000 hashfull 512 "
				+ "tbhits 0 time 1540 pv e7e5 g1f3 b8c6 f1b5";

		assertThat(InfoParser.parse(line, GAME, Color.BLACK, 1)).contains(new Info(GAME, Color.BLACK, 1, 2, 24, 31,
				new Score(-18, null, Score.Bound.UPPER), 1_849_264L, 1_201_000L, 1_540L, List.of("e7e5", "g1f3", "b8c6", "f1b5")));
	}

	@Test
	void readsWinDrawAndLossChances() {
		String line = "info depth 42 seldepth 33 multipv 1 score cp 0 wdl 4 992 4 nodes 35790923 nps 40259755 hashfull 30 "
				+ "tbhits 0 time 889 pv g3g4 d7c6";

		assertThat(InfoParser.parse(line, GAME, Color.WHITE, 60).orElseThrow().score())
			.isEqualTo(new Score(0, null, null, new Wdl(4, 992, 4)));
	}

	@Test
	void marksOutputWhilePondering() {
		Info info = InfoParser.parse("info depth 3 score cp 12 pv g1f3", GAME, Color.WHITE, 2, true).orElseThrow();

		assertThat(info.pondering()).isTrue();
		assertThat(info.ply()).isEqualTo(2);
		assertThat(InfoParser.parse("info depth 3 score cp 12 pv g1f3", GAME, Color.WHITE, 2).orElseThrow().ponder())
			.isNull();
	}

	@Test
	void readsMateAndStopsThePvAtTheFirstTokenThatIsNotAMove() {
		Info info = InfoParser.parse("info depth 5 score mate -3 lowerbound pv e2e4 quit e7e5", GAME, Color.WHITE, 0)
			.orElseThrow();

		assertThat(info.score()).isEqualTo(new Score(null, -3, Score.Bound.LOWER));
		assertThat(info.pv()).containsExactly("e2e4");
	}

	@Test
	void cutsTheVariationAt256Moves() {
		Info info = InfoParser.parse("info depth 99 pv " + "e2e4 ".repeat(300), GAME, Color.WHITE, 0).orElseThrow();

		assertThat(info.pv()).hasSize(InfoParser.MAX_PV);
	}

	@ParameterizedTest
	@ValueSource(strings = { "info string NNUE evaluation using nn.nnue", "info currmove e2e4 currmovenumber 1", "info depth 12 currmove e2e4 currmovenumber 1",
			"info depth x", "info depth", "info score cp", "bestmove e2e4", "info" })
	void skipsLinesWithoutUsableFields(String line) {
		assertThat(InfoParser.parse(line, GAME, Color.WHITE, 0)).isEmpty();
	}
}
