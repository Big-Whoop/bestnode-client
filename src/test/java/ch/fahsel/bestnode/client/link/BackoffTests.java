package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class BackoffTests {

	@Test
	void triesAtOnceThenFromOneSecondDoublingToThirty() {
		assertThat(Backoff.before(1, 0.5)).isZero();
		assertThat(Backoff.before(2, 0.5)).isEqualTo(Duration.ofSeconds(1));
		assertThat(Backoff.before(3, 0.5)).isEqualTo(Duration.ofSeconds(2));
		assertThat(Backoff.before(6, 0.5)).isEqualTo(Duration.ofSeconds(16));
		assertThat(Backoff.before(7, 0.5)).isEqualTo(Duration.ofSeconds(30));
		assertThat(Backoff.before(1_000, 0.5)).isEqualTo(Duration.ofSeconds(30));
	}

	@Test
	void jittersByAtMostTwentyPercentEitherWay() {
		assertThat(Backoff.before(2, 0)).isEqualTo(Duration.ofMillis(800));
		assertThat(Backoff.before(2, 1)).isEqualTo(Duration.ofMillis(1_200));
		assertThat(Backoff.before(100, 1)).isEqualTo(Duration.ofSeconds(36));
	}
}
