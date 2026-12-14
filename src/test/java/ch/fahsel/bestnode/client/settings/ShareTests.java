package ch.fahsel.bestnode.client.settings;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.play.LimitsProperties;
import org.junit.jupiter.api.Test;

/** The setup wizard's three choices set F22's hard limits from the machine (F25). */
class ShareTests {

	private static final Hardware RYZEN = new Hardware(16, 32, 64 * 1024);

	private static final LimitsProperties SAVED = new LimitsProperties(3, null, null, null, "round-robin");

	@Test
	void aLittleIsAQuarterOfTheCoresAndAnEighthOfTheMemory() {
		assertThat(Share.LITTLE.limits(SAVED, RYZEN)).isEqualTo(new LimitsProperties(3, 4, 8.0, 50, "round-robin"));
	}

	@Test
	void halfIsHalfOfBoth() {
		assertThat(Share.HALF.limits(SAVED, RYZEN)).isEqualTo(new LimitsProperties(3, 8, 32.0, 50, "round-robin"));
	}

	@Test
	void mostIsEveryCoreWithTheAutomaticMemory() {
		assertThat(Share.MOST.limits(SAVED, RYZEN)).isEqualTo(new LimitsProperties(3, 16, null, 50, "round-robin"));
	}

	@Test
	void aSmallMachineGetsAtLeastOneThreadAndOneGb() {
		Hardware small = new Hardware(null, 2, 3000);
		assertThat(Share.LITTLE.limits(SAVED, small)).isEqualTo(new LimitsProperties(3, 1, 1.0, 50, "round-robin"));
		assertThat(Share.HALF.limits(SAVED, small)).isEqualTo(new LimitsProperties(3, 1, 1.4, 50, "round-robin"));
	}

	@Test
	void findsTheChoiceTheSavedLimitsAre() {
		assertThat(Share.of(Share.HALF.limits(SAVED, RYZEN), RYZEN)).contains(Share.HALF);
		assertThat(Share.of(new LimitsProperties(null, 5, null, null, null), RYZEN)).isEmpty();
		assertThat(Share.of(new LimitsProperties(null, null, null, null, null), RYZEN)).isEmpty();
	}
}
