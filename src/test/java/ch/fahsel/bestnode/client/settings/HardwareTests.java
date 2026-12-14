package ch.fahsel.bestnode.client.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.fahsel.bestnode.client.play.LimitsProperties;
import ch.fahsel.bestnode.protocol.Limits;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The machine's cores from {@code /proc/cpuinfo}, and the hard limits on it (F22). */
class HardwareTests {

	@Test
	void countsPhysicalCoresByPhysicalAndCoreId() {
		StringBuilder cpuinfo = new StringBuilder();
		// two sockets, two cores each, two threads per core
		for (int processor = 0; processor < 8; processor++) {
			cpuinfo.append("processor\t: ").append(processor).append('\n')
				.append("model name\t: Test CPU\n")
				.append("physical id\t: ").append(processor / 4).append('\n')
				.append("core id\t\t: ").append(processor % 2).append("\n\n");
		}

		assertThat(Hardware.physicalCores(cpuinfo.toString())).isEqualTo(4);
	}

	@Test
	void coresAreUnknownWithoutCoreIdsAndCountAsLogicalCpus() {
		assertThat(Hardware.physicalCores("processor : 0\nBogoMIPS : 50\n\nprocessor : 1\n")).isNull();
		assertThat(new Hardware(null, 12, 0).cores()).isEqualTo(12);
		assertThat(new Hardware(6, 12, 0).cores()).isEqualTo(6);
	}

	@Test
	void emptyLimitsAreTheCoresSeventyFivePercentOfTheMemoryAndHalfForAutoJoin() {
		LimitsProperties automatic = LimitsProperties.automatic();

		assertThat(automatic.limits(16, 64 * 1024)).isEqualTo(new Limits(16, 48 * 1024, 50, Limits.AutoJoinPick.FIRST));
		// rounded down to whole GB, at least 1 GB
		assertThat(automatic.memoryMb(10_000)).isEqualTo(7 * 1024);
		assertThat(automatic.memoryMb(0)).isEqualTo(1024);
		// a small container: all but 1 GB, not 75 % (F31)
		assertThat(automatic.memoryMb(3 * 1024)).isEqualTo(2 * 1024);
		assertThat(automatic.memoryMb(2 * 1024)).isEqualTo(1024);
		assertThat(new LimitsProperties(null, 8, 12.34, 25, "round-robin").limits(16, 64 * 1024))
			.isEqualTo(new Limits(8, Math.round(12.3 * 1024), 25, Limits.AutoJoinPick.ROUND_ROBIN));
	}

	@Test
	void limitsOutOfRangeAreNamedByTheirProperty() {
		assertThatThrownBy(() -> new LimitsProperties(null, 0, null, null, null)).hasMessageContaining("threads");
		assertThatThrownBy(() -> new LimitsProperties(null, null, 0.5, null, null)).hasMessageContaining("memory-gb");
		assertThatThrownBy(() -> new LimitsProperties(null, null, null, 101, null))
			.hasMessageContaining("auto-join-percent");
		assertThatThrownBy(() -> new LimitsProperties(null, null, null, null, "best")).hasMessageContaining("auto-join-pick");
	}

	@Test
	void limitsBeyondTheMachineAreRefused() {
		var machine = new Hardware(8, 16, 32 * 1024);
		ClientSettings fits = new ClientSettings(List.of(), new LimitsProperties(null, 16, 32.0, 0, null), List.of());
		Settings.checkLimits(fits, machine, false);

		assertThatThrownBy(() -> Settings.checkLimits(fits.withLimits(new LimitsProperties(null, 17, null, null, null)),
				machine, false)).hasMessageContaining("bestnode.limits.threads must be at most this machine's 16 threads");
		assertThatThrownBy(() -> Settings.checkLimits(fits.withLimits(new LimitsProperties(null, null, 32.1, null, null)),
				machine, false)).hasMessageContaining("bestnode.limits.memory-gb must be at most this machine's 32.0 GB");
	}

	/** F31: with {@code cpus: 2} and {@code mem_limit: 4g} on a 16-core host. */
	@Test
	void inAContainerTheMachineIsWhatTheContainerAllows() {
		var container = new Hardware(16, 2, 4 * 1024);
		assertThat(container.cores()).isEqualTo(2);
		assertThat(LimitsProperties.automatic().limits(container.cores(), container.memoryMb()))
			.isEqualTo(new Limits(2, 3 * 1024, LimitsProperties.AUTOMATIC_PERCENT, Limits.AutoJoinPick.FIRST));
		// a machine whose cores the JVM may all use is as before
		assertThat(new Hardware(8, 16, 32 * 1024).cores()).isEqualTo(8);
		assertThat(new Hardware(null, 16, 32 * 1024).cores()).isEqualTo(16);

		ClientSettings fits = new ClientSettings(List.of(), new LimitsProperties(null, 2, 4.0, 0, null), List.of());
		Settings.checkLimits(fits, container, true);
		assertThatThrownBy(() -> Settings.checkLimits(fits.withLimits(new LimitsProperties(null, 3, null, null, null)),
				container, true)).hasMessage("The container allows 2 CPUs and 4.0 GB; bestnode.limits.threads: 3");
		assertThatThrownBy(() -> Settings.checkLimits(fits.withLimits(new LimitsProperties(null, null, 4.1, null, null)),
				container, true)).hasMessage("The container allows 2 CPUs and 4.0 GB; bestnode.limits.memory-gb: 4.1");
	}
}
