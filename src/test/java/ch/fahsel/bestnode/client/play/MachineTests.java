package ch.fahsel.bestnode.client.play;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.engine.EngineInfo;
import ch.fahsel.bestnode.client.reactive.LocalMachine;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Limits;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** The cost rule of F22 on the client's guard: footprints against the hard limits and the auto-join share. */
class MachineTests {

	private static final Footprint FOUR = new Footprint(4, 1000);

	private static final Footprint ONE = new Footprint(1, 300);

	@Test
	void oneSeatCostsItsFootprintAndExactlyFittingStarts() {
		var machine = machine(new Limits(4, 1000, 100));

		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", FOUR, false)).isNull();
		assertThat(machine.load()).isEqualTo(new Load(4, 1000, 0, 0, 4, 1000, 4, 1000));
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", new Footprint(1, 1), false))
			.startsWith("over the client's limits: 5 threads and 1001 MB");
	}

	@Test
	void oneThreadOrOneMegabyteMoreDoesNotFit() {
		assertThat(machine(new Limits(3, 1000, 100)).take(UUID.randomUUID(), Color.WHITE, false, "sf", FOUR, false))
			.startsWith("over the client's limits");
		assertThat(machine(new Limits(4, 999, 100)).take(UUID.randomUUID(), Color.WHITE, false, "sf", FOUR, false))
			.startsWith("over the client's limits");
	}

	@Test
	void twoSeatsOfOneGameTakeTurnsWithoutPonderingAndAddUpWithIt() {
		var calm = machine(new Limits(4, 1300, 100));
		UUID game = UUID.randomUUID();
		assertThat(calm.take(game, Color.WHITE, false, "sf", FOUR, false)).isNull();
		assertThat(calm.take(game, Color.BLACK, false, "lc0", ONE, false)).isNull();
		// threads the larger of the two, memory the sum
		assertThat(calm.load().threads()).isEqualTo(4);
		assertThat(calm.load().memoryMb()).isEqualTo(1300);

		var pondering = machine(new Limits(4, 1300, 100));
		UUID other = UUID.randomUUID();
		assertThat(pondering.take(other, Color.WHITE, true, "sf", FOUR, false)).isNull();
		assertThat(pondering.take(other, Color.BLACK, true, "lc0", ONE, false))
			.startsWith("over the client's limits: 5 threads");

		var wider = machine(new Limits(5, 1300, 100));
		UUID third = UUID.randomUUID();
		assertThat(wider.take(third, Color.WHITE, true, "sf", FOUR, false)).isNull();
		assertThat(wider.take(third, Color.BLACK, true, "lc0", ONE, false)).isNull();
		assertThat(wider.load().threads()).isEqualTo(5);
	}

	@Test
	void autoJoinedSeatsAlsoFitTheShareAndSeatsByHandUseWhatItLeaves() {
		// a share of 25 %: 2 of 8 threads, 600 of 2400 MB
		var machine = machine(new Limits(8, 2400, 25));
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", ONE, true)).isNull();
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", ONE, true)).isNull();
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", ONE, true))
			.startsWith("over the client's auto-join share: 3 threads and 900 MB, 2 and 600 MB allowed");
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", ONE, false)).isNull();

		assertThat(machine.load()).isEqualTo(new Load(3, 900, 2, 600, 8, 2400, 2, 600));
	}

	@Test
	void aReleasedSeatFreesItsCostAndTheLimitsAreReadWhenNeeded() {
		var limits = new AtomicReference<>(new Limits(4, 1000, 100));
		var machine = new Machine(source(limits));
		UUID game = UUID.randomUUID();
		assertThat(machine.take(game, Color.WHITE, false, "sf", FOUR, false)).isNull();
		assertThat(machine.games("sf")).isEqualTo(1);

		machine.release(game, Color.WHITE);
		limits.set(new Limits(8, 2000, 100));

		assertThat(machine.games("sf")).isZero();
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", FOUR, false)).isNull();
		assertThat(machine.take(UUID.randomUUID(), Color.WHITE, false, "sf", FOUR, false)).isNull();
		assertThat(machine.games("sf")).isEqualTo(2);
	}

	@Test
	void aSeatIsTakenOnce() {
		var machine = machine(new Limits(8, 8000, 100));
		UUID game = UUID.randomUUID();
		assertThat(machine.take(game, Color.WHITE, false, "sf", ONE, false)).isNull();

		assertThat(machine.take(game, Color.WHITE, false, "sf", ONE, false)).isEqualTo("the seat is already taken");
	}

	@Test
	void aMeasurementTakesTheThreadsFromTheCpuTimeAndAddsTenPercentToThePeakMemory() {
		EngineInfo info = EngineInfo.parse(List.of("id name x", "option name Threads type spin default 1 min 1 max 64",
				"option name Hash type spin default 16 min 1 max 1024", "uciok"));
		var before = new LocalMachine.ProcessUsage(Duration.ofMillis(200), 10_000L);

		// 7.9 s of CPU in 3 s: 3 threads; a peak of 262,144 kB (256 MB) plus 10 % is 282 MB, rounded up to 290 MB
		var measured = Games.Measured.of(info, null, before,
				new LocalMachine.ProcessUsage(Duration.ofMillis(8_100), 262_144L), Duration.ofSeconds(3));
		assertThat(measured).isEqualTo(new Games.Measured(3, 290, false));
		// a search that is too short tells nothing: the Threads it was configured with count
		assertThat(Games.Measured.of(info, null, before, new LocalMachine.ProcessUsage(Duration.ofMillis(900), 1024L),
				Duration.ofMillis(10))).isEqualTo(new Games.Measured(1, 10, false));
		// without the peak (not Linux): Hash plus 64 MB, estimated
		assertThat(Games.Measured.of(info, null, new LocalMachine.ProcessUsage(null, null),
				new LocalMachine.ProcessUsage(null, null), Duration.ofSeconds(3))).isEqualTo(new Games.Measured(1, 80, true));
	}

	@Test
	void thePeakMemoryIsReadFromProcStatus() {
		assertThat(LocalMachine.peakKb("Name:\tstockfish\nVmPeak:\t  500 kB\nVmHWM:\t  262144 kB\nVmRSS:\t 1 kB\n"))
			.isEqualTo(262_144L);
		assertThat(LocalMachine.peakKb("Name:\tx\n")).isNull();
	}

	private static Machine machine(Limits limits) {
		return new Machine(source(new AtomicReference<>(limits)));
	}

	private static MachineLimits source(AtomicReference<Limits> limits) {
		return new MachineLimits() {

			@Override
			public Limits limits() {
				return limits.get();
			}

			@Override
			public Optional<Footprint> footprint(String engine) {
				return Optional.of(ONE);
			}
		};
	}
}
