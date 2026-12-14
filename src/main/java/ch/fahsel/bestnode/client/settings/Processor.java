package ch.fahsel.bestnode.client.settings;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * The processor and system the client runs on (F25), as far as they decide which build of an engine runs here: the
 * operating system, the architecture and the instruction sets, as levels and features that the engine catalogue names.
 *
 * <ul>
 * <li>{@code x86-64}, {@code x86-64-v2} (SSE4.2, POPCNT, SSSE3), {@code x86-64-v3} (AVX2, BMI2, FMA), {@code x86-64-v4}
 * (AVX-512 F, BW, DQ, VL): each level includes the ones below;</li>
 * <li>{@code avx512-vnni}, {@code avx512-vbmi2}, {@code avx-vnni}; {@code slow-pext} on AMD processors before Zen 3,
 * whose PEXT is slow;</li>
 * <li>{@code arm64} and {@code arm64-dotprod}.</li>
 * </ul>
 *
 * A feature that cannot be read counts as missing: the build chosen is then slower, but runs.
 *
 * @param name the processor's name as the system tells it, {@code null} where it does not
 * @param os the operating system
 * @param arch the architecture
 * @param features the levels and features, sorted
 */
public record Processor(String name, Os os, Arch arch, Set<String> features) {

	public static final String X86_64 = "x86-64";

	public static final String X86_64_V2 = "x86-64-v2";

	public static final String X86_64_V3 = "x86-64-v3";

	public static final String X86_64_V4 = "x86-64-v4";

	public static final String AVX512_VNNI = "avx512-vnni";

	public static final String AVX512_VBMI2 = "avx512-vbmi2";

	public static final String AVX_VNNI = "avx-vnni";

	public static final String SLOW_PEXT = "slow-pext";

	public static final String ARM64 = "arm64";

	public static final String ARM64_DOTPROD = "arm64-dotprod";

	public Processor {
		name = name == null || name.isBlank() ? null : name.strip().replaceAll("\\s+", " ");
		features = Set.copyOf(new TreeSet<>(features));
	}

	/** This system, before anything about its processor is known: only the baseline of its architecture. */
	public static Processor ofThisSystem() {
		Arch arch = Arch.current();
		return new Processor(null, Os.current(), arch, baseline(arch));
	}

	/** Whether the processor has every one of these levels and features. */
	public boolean has(Collection<String> required) {
		return features.containsAll(required);
	}

	/** The levels and features as one line, for the log: {@code x86-64-v4 +avx512-vnni}. */
	public String summary() {
		String level = features.contains(X86_64_V4) ? X86_64_V4 : features.contains(X86_64_V3) ? X86_64_V3
				: features.contains(X86_64_V2) ? X86_64_V2 : features.contains(X86_64) ? X86_64
						: features.contains(ARM64) ? ARM64 : arch.label();
		StringBuilder text = new StringBuilder(level);
		features.stream()
			.filter(feature -> !feature.startsWith("x86-64") && !feature.equals(ARM64))
			.forEach(feature -> text.append(" +").append(feature));
		return text.toString();
	}

	/**
	 * Linux's {@code /proc/cpuinfo}: the name from {@code model name} (x86) or {@code Hardware}/{@code Model}, the
	 * features from the first processor's {@code flags} (x86) or {@code Features} (ARM).
	 */
	public static Processor fromCpuinfo(String cpuinfo, Arch arch) {
		String name = null;
		String flags = null;
		String vendor = null;
		Integer family = null;
		for (String line : cpuinfo.lines().toList()) {
			int colon = line.indexOf(':');
			if (colon < 0) {
				continue;
			}
			String key = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
			String value = line.substring(colon + 1).strip();
			switch (key) {
				case "model name" -> name = name == null ? value : name;
				case "hardware", "model" -> name = name == null && !value.matches("[0-9]+") ? value : name;
				case "flags", "features" -> flags = flags == null ? value : flags;
				case "vendor_id" -> vendor = vendor == null ? value : vendor;
				case "cpu family" -> family = family == null && value.matches("[0-9]{1,4}") ? Integer.parseInt(value)
						: family;
				default -> {
				}
			}
		}
		Set<String> raw = flags == null ? Set.of() : Set.of(flags.toLowerCase(Locale.ROOT).split("\\s+"));
		return new Processor(name, Os.LINUX, arch, arch == Arch.ARM64 ? armFeatures(raw.contains("asimddp"))
				: x86Features(raw, "AuthenticAMD".equals(vendor), family));
	}

	/**
	 * The levels and features of an x86-64 processor from its flags in Linux's spelling ({@code avx2}, {@code bmi2},
	 * {@code avx512f}, {@code avx512_vnni}).
	 *
	 * @param amd whether the vendor is AMD
	 * @param family the processor family, {@code null} where unknown
	 */
	public static Set<String> x86Features(Set<String> flags, boolean amd, Integer family) {
		Set<String> features = new HashSet<>(baseline(Arch.X86_64));
		boolean v2 = flags.containsAll(Set.of("sse4_2", "popcnt", "ssse3"));
		boolean v3 = v2 && flags.containsAll(Set.of("avx2", "bmi2", "fma"));
		boolean v4 = v3 && flags.containsAll(Set.of("avx512f", "avx512bw", "avx512dq", "avx512vl"));
		if (v2) {
			features.add(X86_64_V2);
		}
		if (v3) {
			features.add(X86_64_V3);
		}
		if (v4) {
			features.add(X86_64_V4);
			if (flags.contains("avx512_vnni")) {
				features.add(AVX512_VNNI);
			}
			if (flags.contains("avx512_vbmi2")) {
				features.add(AVX512_VBMI2);
			}
		}
		if (v3 && flags.contains("avx_vnni")) {
			features.add(AVX_VNNI);
		}
		// Zen 1 and 2 are family 23 (17h); Zen 3 and later 25 (19h) and up. Before Zen 3, PEXT is microcoded.
		if (v3 && amd && family != null && family < 25) {
			features.add(SLOW_PEXT);
		}
		return features;
	}

	/** The features of an ARM processor. */
	public static Set<String> armFeatures(boolean dotProduct) {
		Set<String> features = new HashSet<>(baseline(Arch.ARM64));
		if (dotProduct) {
			features.add(ARM64_DOTPROD);
		}
		return features;
	}

	/** What every processor of the architecture has. */
	static Set<String> baseline(Arch arch) {
		return switch (arch) {
			case X86_64 -> Set.of(X86_64);
			case ARM64 -> Set.of(ARM64);
			case OTHER -> Set.of();
		};
	}

	/** The operating systems the catalogue knows. */
	public enum Os {

		LINUX("linux"), WINDOWS("windows"), MACOS("macos"), OTHER("other");

		private final String label;

		Os(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}

		/** The system the JVM runs on. */
		public static Os current() {
			return of(System.getProperty("os.name", ""));
		}

		static Os of(String osName) {
			String name = osName.toLowerCase(Locale.ROOT);
			if (name.startsWith("linux")) {
				return LINUX;
			}
			if (name.startsWith("windows")) {
				return WINDOWS;
			}
			if (name.startsWith("mac")) {
				return MACOS;
			}
			return OTHER;
		}

		/** By its label in the catalogue. */
		public static Os ofLabel(String label) {
			return Arrays.stream(values()).filter(os -> os.label.equals(label)).findFirst().orElse(OTHER);
		}
	}

	/** The architectures the catalogue knows. */
	public enum Arch {

		X86_64("x86-64"), ARM64("arm64"), OTHER("other");

		private final String label;

		Arch(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}

		/** The architecture the JVM runs on; an x86-64 JVM under Rosetta counts as x86-64. */
		public static Arch current() {
			return of(System.getProperty("os.arch", ""));
		}

		static Arch of(String osArch) {
			return switch (osArch.toLowerCase(Locale.ROOT)) {
				case "amd64", "x86_64", "x86-64" -> X86_64;
				case "aarch64", "arm64" -> ARM64;
				default -> OTHER;
			};
		}

		/** By its label in the catalogue. */
		public static Arch ofLabel(String label) {
			return Arrays.stream(values()).filter(arch -> arch.label.equals(label)).findFirst().orElse(OTHER);
		}
	}
}
