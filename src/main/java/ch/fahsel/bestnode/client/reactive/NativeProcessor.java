package ch.fahsel.bestnode.client.reactive;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Asks Windows and macOS about the processor through Java's Foreign Function and Memory API (F25): no program is
 * started for it. Windows answers {@code IsProcessorFeaturePresent} and the processor's name in the registry; macOS
 * answers {@code sysctlbyname}. The answers are given in Linux's spelling of the flags ({@code avx2}, {@code avx512f}),
 * so that one mapping turns them into the catalogue's levels. Anything the system does not answer is left out.
 * Blocking only for microseconds, and called from {@link LocalMachine} on its virtual threads all the same.
 */
final class NativeProcessor {

	private static final Logger LOG = LoggerFactory.getLogger(NativeProcessor.class);

	/** {@code IsProcessorFeaturePresent} constants and the Linux flags each stands for. */
	private static final Map<Integer, Set<String>> WINDOWS_FEATURES = Map.of(
			36, Set.of("ssse3"),
			38, Set.of("sse4_2", "popcnt"),
			40, Set.of("avx2", "bmi2", "fma"),
			41, Set.of("avx512f", "avx512bw", "avx512dq", "avx512vl"),
			43, Set.of("asimddp"));

	/** {@code sysctlbyname} keys on macOS and the Linux flag each stands for. */
	private static final Map<String, String> MAC_FEATURES = Map.ofEntries(
			Map.entry("hw.optional.supplementalsse3", "ssse3"),
			Map.entry("hw.optional.sse4_2", "sse4_2"),
			Map.entry("hw.optional.avx2_0", "avx2"),
			Map.entry("hw.optional.bmi2", "bmi2"),
			Map.entry("hw.optional.fma", "fma"),
			Map.entry("hw.optional.avx512f", "avx512f"),
			Map.entry("hw.optional.avx512bw", "avx512bw"),
			Map.entry("hw.optional.avx512dq", "avx512dq"),
			Map.entry("hw.optional.avx512vl", "avx512vl"),
			Map.entry("hw.optional.avx512vnni", "avx512_vnni"),
			Map.entry("hw.optional.arm.FEAT_DotProd", "asimddp"));

	/** {@code HKEY_LOCAL_MACHINE}, a sign-extended 32-bit value on 64-bit Windows. */
	private static final long HKEY_LOCAL_MACHINE = 0x80000002;

	private static final int RRF_RT_REG_SZ = 0x2;

	/** {@code RelationProcessorCore} of {@code LOGICAL_PROCESSOR_RELATIONSHIP}. */
	private static final int RELATION_PROCESSOR_CORE = 0;

	/** Room for the core records of a few thousand cores. */
	private static final int CORE_BUFFER = 256 * 1024;

	private static final Pattern WINDOWS_FAMILY = Pattern.compile("Family ([0-9]{1,4})");

	private NativeProcessor() {
	}

	/**
	 * What Windows tells about the processor.
	 *
	 * @param identifier the {@code PROCESSOR_IDENTIFIER} environment variable, for the vendor and family
	 */
	static ProcessorReport windows(String identifier) {
		Set<String> flags = new HashSet<>();
		String name = null;
		Integer cores = null;
		try (Arena arena = Arena.ofConfined()) {
			Linker linker = Linker.nativeLinker();
			SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", arena);
			MethodHandle present = linker.downcallHandle(kernel32.findOrThrow("IsProcessorFeaturePresent"),
					FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
			for (var feature : WINDOWS_FEATURES.entrySet()) {
				if ((int) present.invokeExact((int) feature.getKey()) != 0) {
					flags.addAll(feature.getValue());
				}
			}
			cores = windowsCores(linker, kernel32, arena).orElse(null);
			name = windowsName(linker, arena).orElse(null);
		}
		catch (Throwable unanswered) {
			// an older Windows without the call, or no access: what was answered stays
			LOG.debug("Windows did not tell everything about the processor: {}", unanswered.toString());
		}
		return new ProcessorReport(name, flags, amd(identifier), family(identifier), null, cores);
	}

	/**
	 * The physical cores: the records {@code GetLogicalProcessorInformationEx} returns for
	 * {@code RelationProcessorCore}, one per core in every processor group.
	 */
	private static Optional<Integer> windowsCores(Linker linker, SymbolLookup kernel32, Arena arena) throws Throwable {
		MethodHandle information = linker.downcallHandle(kernel32.findOrThrow("GetLogicalProcessorInformationEx"),
				FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
						ValueLayout.ADDRESS));
		MemorySegment buffer = arena.allocate(CORE_BUFFER, 8);
		MemorySegment length = arena.allocate(ValueLayout.JAVA_INT);
		length.set(ValueLayout.JAVA_INT, 0, CORE_BUFFER);
		if ((int) information.invokeExact(RELATION_PROCESSOR_CORE, buffer, length) == 0) {
			return Optional.empty();
		}
		int end = length.get(ValueLayout.JAVA_INT, 0);
		int cores = 0;
		int offset = 0;
		while (offset + 8 <= end) {
			int size = buffer.get(ValueLayout.JAVA_INT, offset + 4);
			if (size <= 0) {
				break;
			}
			if (buffer.get(ValueLayout.JAVA_INT, offset) == RELATION_PROCESSOR_CORE) {
				cores++;
			}
			offset += size;
		}
		return cores > 0 ? Optional.of(cores) : Optional.empty();
	}

	private static Optional<String> windowsName(Linker linker, Arena arena) throws Throwable {
		SymbolLookup advapi32 = SymbolLookup.libraryLookup("advapi32", arena);
		MethodHandle get = linker.downcallHandle(advapi32.findOrThrow("RegGetValueW"),
				FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
						ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
		MemorySegment key = arena.allocateFrom("HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0",
				StandardCharsets.UTF_16LE);
		MemorySegment value = arena.allocateFrom("ProcessorNameString", StandardCharsets.UTF_16LE);
		MemorySegment data = arena.allocate(512);
		MemorySegment size = arena.allocate(ValueLayout.JAVA_INT);
		size.set(ValueLayout.JAVA_INT, 0, 512);
		int status = (int) get.invokeExact(MemorySegment.ofAddress(HKEY_LOCAL_MACHINE), key, value, RRF_RT_REG_SZ,
				MemorySegment.NULL, data, size);
		return status == 0 ? Optional.of(data.getString(0, StandardCharsets.UTF_16LE)) : Optional.empty();
	}

	/** What macOS tells about the processor. */
	static ProcessorReport macos() {
		Set<String> flags = new HashSet<>();
		String name = null;
		String vendor = null;
		Integer cores = null;
		try (Arena arena = Arena.ofConfined()) {
			Linker linker = Linker.nativeLinker();
			MethodHandle sysctl = linker.downcallHandle(linker.defaultLookup().findOrThrow("sysctlbyname"),
					FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
							ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
			for (var feature : MAC_FEATURES.entrySet()) {
				MemorySegment out = arena.allocate(ValueLayout.JAVA_LONG);
				MemorySegment length = arena.allocate(ValueLayout.JAVA_LONG);
				length.set(ValueLayout.JAVA_LONG, 0, 8);
				int status = (int) sysctl.invokeExact(arena.allocateFrom(feature.getKey()), out, length,
						MemorySegment.NULL, 0L);
				if (status == 0 && length.get(ValueLayout.JAVA_LONG, 0) >= 4 && out.get(ValueLayout.JAVA_INT, 0) != 0) {
					flags.add(feature.getValue());
				}
			}
			MemorySegment physical = arena.allocate(ValueLayout.JAVA_LONG);
			MemorySegment physicalLength = arena.allocate(ValueLayout.JAVA_LONG);
			physicalLength.set(ValueLayout.JAVA_LONG, 0, 8);
			if ((int) sysctl.invokeExact(arena.allocateFrom("hw.physicalcpu"), physical, physicalLength,
					MemorySegment.NULL, 0L) == 0 && physical.get(ValueLayout.JAVA_INT, 0) > 0) {
				cores = physical.get(ValueLayout.JAVA_INT, 0);
			}
			name = macString(sysctl, arena, "machdep.cpu.brand_string").orElse(null);
			vendor = macString(sysctl, arena, "machdep.cpu.vendor").orElse(null);
		}
		catch (Throwable unanswered) {
			// no answer for the rest: what was answered stays
			LOG.debug("macOS did not tell everything about the processor: {}", unanswered.toString());
		}
		if (flags.contains("sse4_2")) {
			// every Mac with SSE4.2 has POPCNT; macOS names no key for it
			flags.add("popcnt");
		}
		return new ProcessorReport(name, flags, "AuthenticAMD".equals(vendor), null, null, cores);
	}

	private static Optional<String> macString(MethodHandle sysctl, Arena arena, String key) throws Throwable {
		MemorySegment out = arena.allocate(256);
		MemorySegment length = arena.allocate(ValueLayout.JAVA_LONG);
		length.set(ValueLayout.JAVA_LONG, 0, 256);
		int status = (int) sysctl.invokeExact(arena.allocateFrom(key), out, length, MemorySegment.NULL, 0L);
		return status == 0 ? Optional.of(out.getString(0)) : Optional.empty();
	}

	static boolean amd(String identifier) {
		return identifier != null && identifier.contains("AuthenticAMD");
	}

	static Integer family(String identifier) {
		if (identifier == null) {
			return null;
		}
		Matcher matcher = WINDOWS_FAMILY.matcher(identifier);
		return matcher.find() ? Integer.parseInt(matcher.group(1)) : null;
	}
}
