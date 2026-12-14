package ch.fahsel.bestnode.client.settings;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.reactive.ProcessorReport;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The processor's levels and features (F25) from recorded {@code /proc/cpuinfo} lines and from Windows' answers. */
class ProcessorTests {

	private static final String COMMON = "fpu vme de pse tsc msr pae mce cx8 apic sep mtrr pge mca cmov pat pse36 clflush mmx "
			+ "fxsr sse sse2 ht syscall nx lm constant_tsc rep_good nopl pni pclmulqdq cx16 sse4_1 sse4_2 x2apic popcnt "
			+ "aes xsave avx f16c rdrand lahf_lm abm ssse3 movbe";

	private static String x86(String vendor, int family, String model, String flags) {
		return "processor\t: 0\nvendor_id\t: " + vendor + "\ncpu family\t: " + family + "\nmodel name\t: " + model
				+ "\nflags\t\t: " + flags + "\n\nprocessor\t: 1\nmodel name\t: second\nflags\t\t: fpu\n";
	}

	@Test
	void zen2HasV3AndSlowPext() {
		Processor zen2 = Processor.fromCpuinfo(x86("AuthenticAMD", 23, "AMD Ryzen 9 3900X 12-Core Processor",
				COMMON + " fma bmi1 avx2 bmi2 sha_ni"), Processor.Arch.X86_64);

		assertThat(zen2.name()).isEqualTo("AMD Ryzen 9 3900X 12-Core Processor");
		assertThat(zen2.features()).containsExactlyInAnyOrder("x86-64", "x86-64-v2", "x86-64-v3", "slow-pext");
		assertThat(zen2.summary()).isEqualTo("x86-64-v3 +slow-pext");
	}

	@Test
	void zen4HasV4WithVnniAndVbmi2AndFastPext() {
		Processor zen4 = Processor.fromCpuinfo(x86("AuthenticAMD", 25, "AMD Ryzen 9 7950X 16-Core Processor",
				COMMON + " fma bmi1 avx2 bmi2 avx512f avx512dq avx512cd avx512bw avx512vl avx512_vnni avx512_vbmi2"),
				Processor.Arch.X86_64);

		assertThat(zen4.features()).containsExactlyInAnyOrder("x86-64", "x86-64-v2", "x86-64-v3", "x86-64-v4",
				"avx512-vnni", "avx512-vbmi2");
	}

	@Test
	void iceLakeHasV4WithVnniAndVbmi2() {
		Processor iceLake = Processor.fromCpuinfo(x86("GenuineIntel", 6, "Intel(R) Xeon(R) Platinum 8375C CPU @ 2.90GHz",
				COMMON + " fma bmi1 avx2 bmi2 avx512f avx512dq avx512cd avx512bw avx512vl avx512vbmi avx512_vbmi2 avx512_vnni"),
				Processor.Arch.X86_64);

		assertThat(iceLake.has(Set.of("x86-64-v4", "avx512-vnni", "avx512-vbmi2"))).isTrue();
		assertThat(iceLake.features()).doesNotContain("slow-pext", "avx-vnni");
	}

	@Test
	void haswellHasV3Only() {
		Processor haswell = Processor.fromCpuinfo(x86("GenuineIntel", 6, "Intel(R) Core(TM) i7-4770 CPU @ 3.40GHz",
				COMMON + " fma bmi1 avx2 bmi2"), Processor.Arch.X86_64);

		assertThat(haswell.features()).containsExactlyInAnyOrder("x86-64", "x86-64-v2", "x86-64-v3");
	}

	@Test
	void alderLakeHasAvxVnniWithoutAvx512() {
		Processor alderLake = Processor.fromCpuinfo(x86("GenuineIntel", 6, "12th Gen Intel(R) Core(TM) i7-12700K",
				COMMON + " fma bmi1 avx2 bmi2 avx_vnni"), Processor.Arch.X86_64);

		assertThat(alderLake.features()).containsExactlyInAnyOrder("x86-64", "x86-64-v2", "x86-64-v3", "avx-vnni");
	}

	@Test
	void aGenericVirtualMachineHasTheBaselineOnly() {
		Processor vm = Processor.fromCpuinfo(x86("GenuineIntel", 6, "QEMU Virtual CPU version 2.5+",
				"fpu de pse tsc msr pae mce cx8 apic sep mtrr pge mca cmov pse36 clflush mmx fxsr sse sse2 syscall nx lm"),
				Processor.Arch.X86_64);

		assertThat(vm.features()).containsExactly("x86-64");
	}

	@Test
	void aRaspberryPiHasArm64AndDotProductOnlyWhereItHasIt() {
		String pi4 = "processor\t: 0\nBogoMIPS\t: 108.00\nFeatures\t: fp asimd evtstrm crc32 cpuid\nCPU implementer\t: 0x41\n"
				+ "\nHardware\t: BCM2835\nModel\t\t: Raspberry Pi 4 Model B Rev 1.4\n";
		String pi5 = "processor\t: 0\nFeatures\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid "
				+ "asimdrdm lrcpc dcpop asimddp\n\nModel\t\t: Raspberry Pi 5 Model B Rev 1.0\n";

		Processor four = Processor.fromCpuinfo(pi4, Processor.Arch.ARM64);
		Processor five = Processor.fromCpuinfo(pi5, Processor.Arch.ARM64);

		assertThat(four.name()).isEqualTo("BCM2835");
		assertThat(four.features()).containsExactly("arm64");
		assertThat(five.features()).containsExactlyInAnyOrder("arm64", "arm64-dotprod");
	}

	@Test
	void windowsAnswersMapToTheSameLevels() {
		ProcessorReport zen2 = new ProcessorReport("AMD Ryzen 7 3700X 8-Core Processor",
				Set.of("ssse3", "sse4_2", "popcnt", "avx2", "bmi2", "fma"), true, 23, null, null);
		ProcessorReport noAvx = new ProcessorReport(null, Set.of(), false, null, null, null);

		assertThat(Processors.of(zen2, Processor.Os.WINDOWS, Processor.Arch.X86_64).features())
			.containsExactlyInAnyOrder("x86-64", "x86-64-v2", "x86-64-v3", "slow-pext");
		assertThat(Processors.of(noAvx, Processor.Os.WINDOWS, Processor.Arch.X86_64).features()).containsExactly("x86-64");
	}

	@Test
	void systemAndArchitectureFromTheJvmsNames() {
		assertThat(Processor.Os.of("Windows 11")).isEqualTo(Processor.Os.WINDOWS);
		assertThat(Processor.Os.of("Mac OS X")).isEqualTo(Processor.Os.MACOS);
		assertThat(Processor.Os.of("Linux")).isEqualTo(Processor.Os.LINUX);
		assertThat(Processor.Arch.of("amd64")).isEqualTo(Processor.Arch.X86_64);
		assertThat(Processor.Arch.of("aarch64")).isEqualTo(Processor.Arch.ARM64);
		assertThat(Processor.Arch.of("riscv64")).isEqualTo(Processor.Arch.OTHER);
	}
}
