package ch.fahsel.bestnode.client.process;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What to run and how.
 *
 * @param command the executable with its arguments
 * @param environment variables added to the inherited environment
 * @param workingDirectory where the process runs, {@code null} for the client's own
 * @param charset how the process writes its output; Windows console tools use the OEM code page
 * @param timeout how long the process may run before it is ended, {@code null} for no limit: an engine runs as
 *        long as its games, and the UCI layer limits each answer instead
 * @param input lines sent to stdin by {@link ProcessRunner#run} before stdin is closed
 * @param secrets values that never appear in a log or an output tail
 */
public record ProcessRequest(List<String> command, Map<String, String> environment, Path workingDirectory,
		Charset charset, Duration timeout, List<String> input, Set<String> secrets) {

	public ProcessRequest {
		if (command.isEmpty()) {
			throw new IllegalArgumentException("a process needs a command");
		}
		command = List.copyOf(command);
		environment = Map.copyOf(environment);
		Objects.requireNonNull(charset, "charset");
		input = List.copyOf(input);
		secrets = Set.copyOf(secrets);
	}

	/** A request for the command, in the platform's native charset, with a one hour timeout. */
	public static ProcessRequest of(String... command) {
		return new ProcessRequest(List.of(command), Map.of(), null,
				Charset.forName(System.getProperty("native.encoding")), Duration.ofHours(1), List.of(), Set.of());
	}

	public ProcessRequest withEnvironment(String name, String value) {
		Map<String, String> changed = new LinkedHashMap<>(environment);
		changed.put(name, value);
		return new ProcessRequest(command, changed, workingDirectory, charset, timeout, input, secrets);
	}

	public ProcessRequest withWorkingDirectory(Path directory) {
		return new ProcessRequest(command, environment, directory, charset, timeout, input, secrets);
	}

	public ProcessRequest withCharset(Charset changed) {
		return new ProcessRequest(command, environment, workingDirectory, changed, timeout, input, secrets);
	}

	public ProcessRequest withTimeout(Duration changed) {
		return new ProcessRequest(command, environment, workingDirectory, charset, changed, input, secrets);
	}

	/** A request for a process that runs until it exits or is cancelled. */
	public ProcessRequest withoutTimeout() {
		return new ProcessRequest(command, environment, workingDirectory, charset, null, input, secrets);
	}

	public ProcessRequest withInput(String... lines) {
		List<String> changed = new ArrayList<>(input);
		changed.addAll(List.of(lines));
		return new ProcessRequest(command, environment, workingDirectory, charset, timeout, changed, secrets);
	}

	/** Marks a value as secret, for example a password sent over stdin. */
	public ProcessRequest withSecret(String secret) {
		Set<String> changed = new LinkedHashSet<>(secrets);
		changed.add(secret);
		return new ProcessRequest(command, environment, workingDirectory, charset, timeout, input, changed);
	}

	/** The text with every secret replaced. */
	public String mask(String text) {
		String masked = text;
		for (String secret : secrets) {
			if (!secret.isEmpty()) {
				masked = masked.replace(secret, "********");
			}
		}
		return masked;
	}

	/** The command line as it may be logged. */
	@Override
	public String toString() {
		return mask(String.join(" ", command));
	}
}
