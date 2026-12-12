package ch.fahsel.bestnode.client.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class UciOptionParserTests {

	/** Lines as Stockfish 17 writes them. */
	@Test
	void readsEveryTypeFromRealLines() {
		EngineInfo info = EngineInfo.parse(List.of("Stockfish 17 by the Stockfish developers (see AUTHORS file)",
				"id name Stockfish 17", "id author the Stockfish developers (see AUTHORS file)", "",
				"option name Debug Log File type string default <empty>",
				"option name NumaPolicy type string default auto",
				"option name Threads type spin default 1 min 1 max 1024",
				"option name Hash type spin default 16 min 1 max 33554432", "option name Clear Hash type button",
				"option name Ponder type check default false",
				"option name MultiPV type spin default 1 min 1 max 256",
				"option name Skill Level type spin default 20 min 0 max 20",
				"option name UCI_Elo type spin default 1320 min 1320 max 3190",
				"option name SyzygyPath type string default <empty>",
				"option name Analysis Contempt type combo default Both var Off var White var Black var Both",
				"uciok"));

		assertThat(info.name()).isEqualTo("Stockfish 17");
		assertThat(info.author()).isEqualTo("the Stockfish developers (see AUTHORS file)");
		assertThat(info.options()).containsExactly(new UciOption.Text("Debug Log File", ""),
				new UciOption.Text("NumaPolicy", "auto"), new UciOption.Spin("Threads", 1, 1, 1024),
				new UciOption.Spin("Hash", 16, 1, 33554432), new UciOption.Button("Clear Hash"),
				new UciOption.Check("Ponder", false), new UciOption.Spin("MultiPV", 1, 1, 256),
				new UciOption.Spin("Skill Level", 20, 0, 20), new UciOption.Spin("UCI_Elo", 1320, 1320, 3190),
				new UciOption.Text("SyzygyPath", ""),
				new UciOption.Combo("Analysis Contempt", "Both", List.of("Off", "White", "Black", "Both")));
	}

	@Test
	void readsValuesWithSpacesAndNamesWithKeywords() {
		assertThat(UciOptionParser.parse("option name Style type combo default Very Solid var Very Solid var Risky"))
			.contains(new UciOption.Combo("Style", "Very Solid", List.of("Very Solid", "Risky")));
		assertThat(UciOptionParser.parse("option name Use default book type check default true"))
			.contains(new UciOption.Check("Use default book", true));
		assertThat(UciOptionParser.parse("option name Book File type string default C:\\books\\my book.bin"))
			.contains(new UciOption.Text("Book File", "C:\\books\\my book.bin"));
	}

	@Test
	void skipsLinesItCannotRead() {
		assertThat(UciOptionParser.parse("option name Hash type spin default sixteen min 1 max 64")).isEmpty();
		assertThat(UciOptionParser.parse("option name Hash type spin default 16")).isEmpty();
		assertThat(UciOptionParser.parse("option type spin default 1 min 1 max 2")).isEmpty();
		assertThat(UciOptionParser.parse("option name Odd type slider default 1")).isEmpty();
		assertThat(UciOptionParser.parse("option name Odd type combo default A")).isEmpty();
		assertThat(UciOptionParser.parse("option nonsense")).isEmpty();

		EngineInfo info = EngineInfo.parse(List.of("option name Hash type spin default x min 1 max 2",
				"option name Ponder type check default false", "uciok"));
		assertThat(info.options()).containsExactly(new UciOption.Check("Ponder", false));
	}

	@Test
	void findsOptionsIgnoringCase() {
		EngineInfo info = new EngineInfo("e", "a", List.of(new UciOption.Spin("Hash", 16, 1, 64)));

		assertThat(info.option("hash")).isPresent();
		assertThat(info.option("Threads")).isEmpty();
	}
}
