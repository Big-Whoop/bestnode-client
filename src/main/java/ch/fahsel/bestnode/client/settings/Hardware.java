package ch.fahsel.bestnode.client.settings;

import java.lang.management.ManagementFactory;
import java.util.HashSet;
import java.util.Set;

/**
 * What the client's machine has (F20): its physical cores, its logical CPUs (hardware threads) and its memory. The
 * limits' automatic values, the {@code cores} the server learns and the budget of the engines page come from it.
 *
 * @param physicalCores the physical cores, {@code null} where they are not known (no {@code /proc/cpuinfo})
 * @param logicalCpus the logical CPUs the client may use: all hardware threads, or what a container allows
 * @param memoryMb the memory in MB, the container's limit in a container; 0 where it is not known
 */
public record Hardware(Integer physicalCores, int logicalCpus, long memoryMb) {

	public Hardware {
		if (logicalCpus < 1) {
			throw new IllegalArgumentException("a machine has at least one logical CPU: " + logicalCpus);
		}
	}

	/**
	 * The physical cores, or the logical CPUs where the cores are not known or where the client may use fewer CPUs
	 * than the machine has cores: a container or a control group with a CPU limit, which the JVM's count of the
	 * logical CPUs follows while {@code /proc/cpuinfo} still shows the whole machine (F31).
	 */
	public int cores() {
		return physicalCores == null ? logicalCpus : Math.min(physicalCores, logicalCpus);
	}

	/** This machine as the JVM sees it, with the physical cores read elsewhere. */
	static Hardware ofThisMachine(Integer physicalCores) {
		long memory = ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
				? os.getTotalMemorySize() / (1024 * 1024) : 0;
		return new Hardware(physicalCores, Runtime.getRuntime().availableProcessors(), memory);
	}

	/**
	 * The physical cores in the text of Linux's {@code /proc/cpuinfo}: distinct pairs of {@code physical id} and
	 * {@code core id}, or {@code null} when the text names none.
	 */
	static Integer physicalCores(String cpuinfo) {
		Set<String> cores = new HashSet<>();
		String physical = "0";
		String core = null;
		for (String line : (cpuinfo + "\n\n").lines().toList()) {
			if (line.isBlank()) {
				if (core != null) {
					cores.add(physical + "/" + core);
				}
				physical = "0";
				core = null;
				continue;
			}
			int colon = line.indexOf(':');
			if (colon < 0) {
				continue;
			}
			String key = line.substring(0, colon).strip();
			String value = line.substring(colon + 1).strip();
			if (key.equals("physical id")) {
				physical = value;
			}
			else if (key.equals("core id")) {
				core = value;
			}
		}
		return cores.isEmpty() ? null : cores.size();
	}
}
