package ch.fahsel.bestnode.client.engine;

import ch.fahsel.bestnode.protocol.Footprint;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.TreeMap;

/**
 * {@code bestnode.engines[].footprint}: what one process of the engine used when it was measured (F22, ADR 0035 of
 * bestnode-server), and for which configuration, so that a change of the engine makes it stale.
 *
 * @param threads the threads it searched with: its {@code Threads}, or more where it used more CPU time
 * @param memoryMb its peak resident memory plus 10 %, in MB; or its {@code Hash} plus 64 MB where the peak cannot be
 *        read
 * @param measuredAt when it was measured
 * @param estimated whether the memory is the estimate from {@code Hash}, not a measurement
 * @param binary the size and modification time of the command's file when it was measured, {@code unknown} where the
 *        command is not a file
 * @param setup a digest of the command, arguments, working directory and options it was measured with
 */
public record FootprintProperties(int threads, long memoryMb, Instant measuredAt, boolean estimated, String binary,
		String setup) {

	/** The footprint as the protocol carries it. */
	public Footprint footprint() {
		return new Footprint(threads, memoryMb);
	}

	/**
	 * Whether it was measured for the engine as configured now, with the command's file as it is now, and is in the
	 * range a server accepts (a file edited by hand may hold anything).
	 */
	public boolean currentFor(EngineProperties.Engine engine, String binaryNow) {
		return setup(engine).equals(setup) && Objects.equals(binaryNow, binary) && threads >= 1
				&& threads <= Footprint.MAX_THREADS && memoryMb >= 1 && memoryMb <= Footprint.MAX_MEMORY_MB;
	}

	/** A digest of what the measurement depends on, besides the command's file: command, arguments, folder, options. */
	public static String setup(EngineProperties.Engine engine) {
		StringBuilder text = new StringBuilder();
		text.append(engine.command()).append('\0');
		engine.arguments().forEach(argument -> text.append(argument).append('\0'));
		text.append('\1').append(engine.workingDirectory()).append('\1');
		// in a fixed order, so that options written in another order are the same setup
		new TreeMap<>(engine.options())
			.forEach((name, value) -> text.append(name).append('=').append(value).append('\0'));
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest, 0, 12);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("every Java has SHA-256", ex);
		}
	}
}
