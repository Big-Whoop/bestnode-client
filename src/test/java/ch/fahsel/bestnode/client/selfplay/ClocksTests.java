package ch.fahsel.bestnode.client.selfplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ClocksTests {

	@Test
	void aMoveTakesItsTimeOffAndAddsTheIncrement() {
		Clocks clocks = Clocks.start(Duration.ofSeconds(60), Duration.ofSeconds(1));

		Clocks afterWhite = clocks.after(Color.WHITE, Duration.ofMillis(2500));
		Clocks afterBlack = afterWhite.after(Color.BLACK, Duration.ofMillis(300));

		assertThat(afterWhite.white()).isEqualTo(Duration.ofMillis(58500));
		assertThat(afterWhite.black()).isEqualTo(Duration.ofSeconds(60));
		assertThat(afterBlack.black()).isEqualTo(Duration.ofMillis(60700));
		assertThat(afterBlack.remaining(Color.WHITE)).isEqualTo(Duration.ofMillis(58500));
		assertThat(afterBlack).hasToString("white 0:58.5, black 1:00.7");
	}
}
