package ch.fahsel.bestnode.client.engine;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.protocol.AutoJoin;
import ch.fahsel.bestnode.protocol.Variant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AutoJoinPropertiesTests {

	private static AutoJoinProperties blitz(boolean enabled) {
		return new AutoJoinProperties(enabled, List.of("standard"), 60, 604, 3, "off", List.of("round-robin"), 500, 2,
				List.of("peter"));
	}

	@Test
	void anEngineThatJoinsSendsItsCriteria() {
		assertThat(blitz(true).criteria()).contains(new AutoJoin(List.of(Variant.STANDARD), 60, 604, 3,
				AutoJoin.Ponder.OFF, List.of("round-robin"), 500, 2, List.of("peter")));
	}

	@Test
	void emptyListsAndAnyPonderMeanAny() {
		assertThat(new AutoJoinProperties(true, null, null, null, null, "any", null, null, null, null).criteria())
			.contains(new AutoJoin(null, null, null, null, AutoJoin.Ponder.ANY, null, null, null, null));
		assertThat(new AutoJoinProperties(true, List.of(), null, null, null, " ", List.of(), null, null, List.of())
			.criteria()).contains(new AutoJoin(null, null, null, null, null, null, null, null, null));
	}

	@Test
	void ponderOnAndOffReadAsYamlBooleansStillMeanOnAndOff() {
		assertThat(new AutoJoinProperties(true, null, null, null, null, "false", null, null, null, null).ponder())
			.isEqualTo("off");
		assertThat(new AutoJoinProperties(true, null, null, null, null, "true", null, null, null, null).ponder())
			.isEqualTo("on");
	}

	@Test
	void anEngineThatDoesNotJoinSendsNone() {
		assertThat(blitz(false).criteria()).isEmpty();
		assertThat(AutoJoinProperties.off().criteria()).isEmpty();
	}

	@Test
	void valuesOutOfRangeAreNamedByTheirProperty() {
		assertThat(blitz(true).problem()).isEmpty();
		assertThat(new AutoJoinProperties(false, List.of("crazyhouse"), null, null, null, null, null, null, null, null)
			.problem()).hasValueSatisfying(problem -> assertThat(problem).startsWith("variants: crazyhouse"));
		assertThat(new AutoJoinProperties(true, null, null, null, null, "sometimes", null, null, null, null).problem())
			.hasValueSatisfying(problem -> assertThat(problem).startsWith("ponder:"));
		assertThat(new AutoJoinProperties(true, null, null, null, null, null, List.of("Swiss!"), null, null, null)
			.problem()).hasValueSatisfying(problem -> assertThat(problem).startsWith("formats:"));
		assertThat(new AutoJoinProperties(true, null, null, null, null, null, null, null, 17, null).problem())
			.hasValueSatisfying(problem -> assertThat(problem).startsWith("max-tournaments:"));
		assertThat(new AutoJoinProperties(true, null, 600, 60, null, null, null, null, null, null).problem())
			.isPresent();
		assertThat(new AutoJoinProperties(true, null, null, null, 9, null, null, null, null, null).problem())
			.hasValueSatisfying(problem -> assertThat(problem).startsWith("max-multi-pv:"));
	}
}
