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
		Settings.checkLimits(fits, machine);

		assertThatThrownBy(() -> Settings.checkLimits(fits.withLimits(new LimitsProperties(null, 17, null, null, null)),
				machine)).hasMessageContaining("bestnode.limits.threads must be at most this machine's 16 threads");
		assertThatThrownBy(() -> Settings.checkLimits(fits.withLimits(new LimitsProperties(null, null, 32.1, null, null)),
				machine)).hasMessageContaining("bestnode.limits.memory-gb must be at most this machine's 32.0 GB");
	}
}
