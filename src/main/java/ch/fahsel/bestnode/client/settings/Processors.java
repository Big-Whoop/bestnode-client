package ch.fahsel.bestnode.client.settings;

import ch.fahsel.bestnode.client.reactive.ProcessorReport;
import java.util.Set;

/** Turns what the system told about its processor into the catalogue's levels and features (F25). */
final class Processors {

	private Processors() {
	}

	static Processor of(ProcessorReport report, Processor.Os os, Processor.Arch arch) {
		if (report.cpuinfo() != null) {
			Processor linux = Processor.fromCpuinfo(report.cpuinfo(), arch);
			return new Processor(linux.name(), os, arch, linux.features());
		}
		return new Processor(report.name(), os, arch, switch (arch) {
			case X86_64 -> Processor.x86Features(report.flags(), report.amd(), report.family());
			case ARM64 -> Processor.armFeatures(report.flags().contains("asimddp"));
			case OTHER -> Set.of();
		});
	}
}
