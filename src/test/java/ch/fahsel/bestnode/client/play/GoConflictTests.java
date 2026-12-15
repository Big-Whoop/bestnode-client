package ch.fahsel.bestnode.client.play;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Go;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GoConflictTests {

	private static final UUID GAME = UUID.randomUUID();

	@Test
	void takesAClockAStageWithMovesAndATimePerMove() {
		assertThat(Games.conflict(new Go(GAME, Color.WHITE, List.of(), 60_000, 60_000, 1_000, 1_000))).isNull();
		assertThat(Games.conflict(new Go(GAME, Color.WHITE, List.of(), 300_000, 300_000, 0, 0, 40, null))).isNull();
		assertThat(Games.conflict(new Go(GAME, Color.WHITE, List.of(), 5_000, 5_000, 0, 0, null, 5_000L))).isNull();
	}

	@Test
	void refusesFieldsThatContradictEachOther() {
		assertThat(Games.conflict(new Go(GAME, Color.WHITE, List.of(), 5_000, 5_000, 0, 0, 40, 5_000L)))
			.contains("both");
		assertThat(Games.conflict(new Go(GAME, Color.WHITE, List.of(), 5_000, 5_000, 0, 0, null, 0L)))
			.contains("not positive");
		assertThat(Games.conflict(new Go(GAME, Color.WHITE, List.of(), 5_000, 5_000, 0, 0, 0, null))).contains("below 1");
	}
}
