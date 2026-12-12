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

		assertThat(machine.take(game, Color.WHITE, false)).isNull();
		assertThat(machine.takeReading(reading)).isTrue();
		assertThat(machine.load()).isEqualTo(new Load(2, 1, 2, 1));
		assertThat(machine.takeReading(new Object())).isFalse();
		assertThat(machine.take(UUID.randomUUID(), Color.BLACK, false)).startsWith("over the client's limits");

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
}
