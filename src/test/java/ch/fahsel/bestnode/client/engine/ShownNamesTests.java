package ch.fahsel.bestnode.client.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShownNamesTests {

	private static EngineProperties.Engine engine(String key, String command, String displayName) {
		return new EngineProperties.Engine(key, command, List.of(), null, Map.of(), true, null, displayName, null, null);
	}

	private static Map<String, ShownNames.Shown> shown(List<EngineProperties.Engine> engines,
			Map<String, String> idNames) {
		return ShownNames.of(engines, key -> Optional.ofNullable(idNames.get(key)));
	}

	@Test
	void showsTheDisplayNameElseTheUciNameElseTheFileName() {
		var engines = List.of(engine("k7m2q9xd", "/opt/halogen", "Halogen dev"),
				engine("a1b2c3d4", "/usr/games/stockfish", null), engine("e5f6g7h8", "C:\\engines\\Lc0.EXE", null));
		var names = shown(engines, Map.of("k7m2q9xd", "Halogen 16.0.0", "a1b2c3d4", "Stockfish 17.1"));
		assertThat(names.get("k7m2q9xd")).isEqualTo(new ShownNames.Shown("Halogen dev", null));
		assertThat(names.get("a1b2c3d4")).isEqualTo(new ShownNames.Shown("Stockfish 17.1", null));
		assertThat(names.get("e5f6g7h8")).isEqualTo(new ShownNames.Shown("Lc0", null));
	}

	@Test
	void numbersEnginesWhoseDefaultNamesCollideInConfigurationOrder() {
		var engines = List.of(engine("one", "/a/sf", null), engine("two", "/b/sf", null), engine("three", "/c/sf", null));
		var names = shown(engines, Map.of("one", "Stockfish 17.1", "two", "stockfish 17.1", "three", "Stockfish 17.1"));
		assertThat(names.get("one")).isEqualTo(new ShownNames.Shown("Stockfish 17.1", "Stockfish 17.1"));
		assertThat(names.get("two")).isEqualTo(new ShownNames.Shown("stockfish 17.1 (2)", "stockfish 17.1"));
		assertThat(names.get("three")).isEqualTo(new ShownNames.Shown("Stockfish 17.1 (3)", "Stockfish 17.1"));
	}

	@Test
	void aDisplayNameKeepsItsNameAndTheDefaultIsNumbered() {
		var engines = List.of(engine("one", "/a/sf", null), engine("two", "/b/sf", "Stockfish 17.1"));
		var names = shown(engines, Map.of("one", "Stockfish 17.1"));
		assertThat(names.get("two").name()).isEqualTo("Stockfish 17.1");
		assertThat(names.get("one")).isEqualTo(new ShownNames.Shown("Stockfish 17.1 (2)", "Stockfish 17.1"));
	}

	@Test
	void cutsALongUciNameSoThatEvenANumberedOneFitsFortyCharacters() {
		String longName = "Some Engine With A Rather Long Name 2026.12.14 dev build";
		var engines = List.of(engine("one", "/a/x", null), engine("two", "/b/x", null));
		var names = shown(engines, Map.of("one", longName, "two", longName));
		assertThat(names.get("one").name()).hasSize(40).isEqualTo(longName.substring(0, 40));
		assertThat(names.get("two").name()).hasSizeLessThanOrEqualTo(40).endsWith(" (2)");
	}

	@Test
	void dropsControlCharactersFromTheUciName() {
		var names = shown(List.of(engine("one", "/a/x", null)), Map.of("one", "Bad\tName\u0007"));
		assertThat(names.get("one").name()).isEqualTo("BadName");
	}

	@Test
	void logsAnEngineByItsShownNameAndKey() {
		var names = shown(List.of(engine("k7m2q9xd", "/a/x", null)), Map.of("k7m2q9xd", "Halogen 16.0.0"));
		assertThat(ShownNames.logged(names, "k7m2q9xd")).isEqualTo("Halogen 16.0.0 [k7m2q9xd]");
		assertThat(ShownNames.logged(names, "gone")).isEqualTo("gone");
	}

	@Test
	void refusesDisplayNamesThatAreTooLongHaveControlCharactersOrAreGivenTwice() {
		assertThatThrownBy(() -> EngineProperties.checked(List.of(engine("one", "/a/x", "x".repeat(41)))))
			.hasMessageContaining("bestnode.engines[0].display-name must be at most 40");
		assertThatThrownBy(() -> EngineProperties.checked(List.of(engine("one", "/a/x", "a\tb"))))
			.hasMessageContaining("control characters");
		assertThatThrownBy(() -> EngineProperties.checked(List.of(engine("one", "/a/x", "Mine"),
				engine("two", "/b/x", "MINE")))).hasMessageContaining("bestnode.engines[1].display-name");
		assertThat(EngineProperties.checked(List.of(engine("one", "/a/x", "  "))).getFirst().displayName()).isNull();
	}
}
