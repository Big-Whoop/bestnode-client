package ch.fahsel.bestnode.client.reactive;

import java.util.Set;

/**
 * What the system told about its processor (F25), before it is mapped to the catalogue's levels.
 *
 * @param name the processor's name, {@code null} where not told
 * @param flags the instruction set flags in Linux's spelling ({@code avx2}, {@code avx512_vnni}, {@code asimddp})
 * @param amd whether the vendor is AMD
 * @param family the processor family, {@code null} where not told
 * @param cpuinfo Linux's {@code /proc/cpuinfo}, {@code null} on other systems
 * @param cores the physical cores where the system told them apart from {@code /proc/cpuinfo}, else {@code null}
 */
public record ProcessorReport(String name, Set<String> flags, boolean amd, Integer family, String cpuinfo,
		Integer cores) {

	public ProcessorReport {
		flags = Set.copyOf(flags);
	}

	/** A report from Linux, all in {@code /proc/cpuinfo}. */
	public static ProcessorReport ofCpuinfo(String cpuinfo) {
		return new ProcessorReport(null, Set.of(), false, null, cpuinfo, null);
	}
}
