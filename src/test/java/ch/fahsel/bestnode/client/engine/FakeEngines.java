package ch.fahsel.bestnode.client.engine;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Configures the fake UCI engine of the test resources, {@code engine/FakeEngine.java}. */
public final class FakeEngines {

	/** Short limits, so that a test of a timeout does not wait long. */
	public static final EngineProperties.Uci LIMITS = new EngineProperties.Uci(Duration.ofSeconds(20),
			Duration.ofMillis(500), Duration.ofSeconds(3));

	private FakeEngines() {
	}

	/** The fake engine under this name, with its flags. */
	public static EngineProperties.Engine engine(String name, Map<String, String> options, String... flags) {
		List<String> arguments = new ArrayList<>(List.of("-cp", chesslib(), source().toString()));
		arguments.addAll(Arrays.asList(flags));
		return new EngineProperties.Engine(name, java(), arguments, null, options, true);
	}

	public static EngineProperties.Engine engine(String name, String... flags) {
		return engine(name, Map.of(), flags);
	}

	/** The source of the fake engine, also for {@code --child}. */
	public static Path source() {
		try {
			return Path.of(FakeEngines.class.getResource("/engine/FakeEngine.java").toURI());
		}
		catch (URISyntaxException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** The pids the engines wrote to the file, none if it does not exist. */
	public static List<Long> pids(Path file) {
		try {
			return Files.exists(file) ? Files.readAllLines(file).stream().map(Long::parseLong).toList() : List.of();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** The lines an engine received, none if it received none. */
	public static List<String> received(Path log) {
		try {
			return Files.exists(log) ? Files.readAllLines(log) : List.of();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static String java() {
		return ProcessHandle.current().info().command().orElse("java");
	}

	private static String chesslib() {
		return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
			.filter(entry -> entry.contains("chesslib"))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("chesslib is not on the test class path"));
	}
}
