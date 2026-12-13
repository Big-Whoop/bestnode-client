package ch.fahsel.bestnode.client.play;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Limits;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Reading an engine's options counts as a loaded engine (F10), against limits that change while it runs. */
class MachineTests {

	@Test
	void readingAnEngineTakesALoadedSlot() {
		var limits = new AtomicReference<>(new Limits(2, 1));
		var machine = new Machine(limits::get);
		Object reading = new Object();
		UUID game = UUID.randomUUID();

		assertThat(machine.take(game, Color.WHITE, false, "sf", null)).isNull();
		assertThat(machine.takeReading(reading)).isTrue();
		assertThat(machine.load()).isEqualTo(new Load(2, 1, 2, 1));
		assertThat(machine.takeReading(new Object())).isFalse();
		assertThat(machine.take(UUID.randomUUID(), Color.BLACK, false, "sf", null)).startsWith("over the client's limits");

		machine.releaseReading(reading);
		assertThat(machine.load()).isEqualTo(new Load(1, 1, 2, 1));
		assertThat(machine.takeReading(new Object())).isTrue();
	}

	@Test
	void theLimitsAreReadWhenTheyAreNeeded() {
		var limits = new AtomicReference<>(new Limits(1, 1));
		var machine = new Machine(limits::get);
		assertThat(machine.takeReading(new Object())).isTrue();
		assertThat(machine.takeReading(new Object())).isFalse();

		limits.set(new Limits(2, 1));

		assertThat(machine.takeReading(new Object())).isTrue();
		assertThat(machine.load()).isEqualTo(new Load(2, 0, 2, 1));
	}

	@Test
	void anEngineTakesNoMoreGamesThanItsParallelAllows() {
		var machine = new Machine(() -> new Limits(8, 8));
		for (int i = 0; i < 6; i++) {
			assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", 6)).isNull();
		}

		assertThat(machine.take(UUID.randomUUID(), Color.BLACK, false, "sf", 6))
			.isEqualTo("over the engine's parallel games: 6");
		assertThat(machine.games("sf")).isEqualTo(6);
		assertThat(machine.take(UUID.randomUUID(), Color.BLACK, false, "other", 1)).isNull();
	}

	@Test
	void aGameOfTwoOwnEnginesCountsOncePerEngine() {
		var machine = new Machine(() -> new Limits(8, 8));
		UUID game = UUID.randomUUID();
		assertThat(machine.take(game, Color.WHITE, false, "sf", 1)).isNull();
		assertThat(machine.take(game, Color.BLACK, false, "lc0", 1)).isNull();

		assertThat(machine.games("sf")).isEqualTo(1);
		assertThat(machine.games("lc0")).isEqualTo(1);
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", 1)).startsWith("over the engine's");

		machine.release(game, Color.WHITE);
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", 1)).isNull();
	}
}
