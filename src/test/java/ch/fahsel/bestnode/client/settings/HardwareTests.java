package ch.fahsel.bestnode.client.settings;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The machine's cores from {@code /proc/cpuinfo}, and the budget of search threads and hash (F20). */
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
	void theBudgetIsTheSmallerOfBusyTimesTheLargestAndTheSumOverTheEngines() {
		var six = engine("sf", 6, Map.of("Threads", "1", "Hash", "256"));
		var two = engine("lc0", 1, Map.of("Threads", "2"));

		assertThat(Budget.of(List.of(six, two), 8)).isEqualTo(new Budget(8, 6 * 256 + 16));
		assertThat(Budget.of(List.of(six, two), 2)).isEqualTo(new Budget(4, 512));
		assertThat(Budget.of(List.of(engine("x", null, Map.of())), 4)).isEqualTo(new Budget(4, 64));
		assertThat(Budget.of(List.of(six.withEnabled(false)), 4)).isEqualTo(new Budget(0, 0));
	}

	private static EngineProperties.Engine engine(String name, Integer parallel, Map<String, String> options) {
		return new EngineProperties.Engine(name, "/x", List.of(), null, options, true, parallel);
	}
}
