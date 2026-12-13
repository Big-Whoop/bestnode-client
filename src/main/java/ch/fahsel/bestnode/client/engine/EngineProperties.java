package ch.fahsel.bestnode.client.engine;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.engines} and {@code bestnode.uci}: the engines the client may start, and how long it waits
 * for their answers. The client starts no program that is not listed here.
 *
 * @param engines the engines, by unique name
 * @param uci the limits of the UCI conversation
 */
@ConfigurationProperties("bestnode")
public record EngineProperties(@DefaultValue List<Engine> engines, @DefaultValue Uci uci) {

	/** The most games one engine may play at once (F20), as the server allows by default. */
	public static final int MAX_PARALLEL = 64;

	public EngineProperties {
		engines = checked(engines);
	}

	/**
	 * The engines, checked: names and commands set, names unique.
	 *
	 * @throws IllegalArgumentException naming the property that is wrong
	 */
	public static List<Engine> checked(List<Engine> engines) {
		List<Engine> copy = List.copyOf(engines);
		Set<String> names = new HashSet<>();
		for (int i = 0; i < copy.size(); i++) {
			Engine engine = copy.get(i);
			if (engine.name() == null || engine.name().isBlank()) {
				throw new IllegalArgumentException("bestnode.engines[" + i + "].name must not be blank");
			}
			if (engine.command() == null || engine.command().isBlank()) {
				throw new IllegalArgumentException("bestnode.engines[" + i + "].command must not be blank");
			}
			if (engine.parallel() != null && (engine.parallel() < 1 || engine.parallel() > MAX_PARALLEL)) {
				throw new IllegalArgumentException("bestnode.engines[" + i + "].parallel must be 1 to " + MAX_PARALLEL
						+ " or empty: " + engine.parallel());
			}
			if (!names.add(engine.name())) {
				throw new IllegalArgumentException(
						"bestnode.engines[" + i + "].name: " + engine.name() + " is configured twice");
			}
			if (engine.autoJoin() != null) {
				int index = i;
				engine.autoJoin().problem().ifPresent(problem -> {
					throw new IllegalArgumentException("bestnode.engines[" + index + "].auto-join." + problem);
				});
			}
		}
		return copy;
	}

	/** The engine with this name, if one is configured. */
	public Optional<Engine> engine(String name) {
		return engines.stream().filter(engine -> engine.name().equals(name)).findFirst();
	}

	/**
	 * One engine.
	 *
	 * @param name unique, used in logs, file names and the PGN
	 * @param command the executable
	 * @param arguments its arguments
	 * @param workingDirectory where it runs, {@code null} for the client's own
	 * @param options the UCI options to set, by name; a name with spaces or underscores is written in brackets,
	 *        {@code "[Skill Level]": 10}
	 * @param enabled whether it plays; a disabled engine is neither announced nor started for a game (F10)
	 * @param parallel how many games it may play at once, 1 to 64; {@code null} for no cap of its own (F20)
	 * @param autoJoin which tournaments it joins by itself, or {@code null} for none (F21)
	 */
	public record Engine(String name, String command, @DefaultValue List<String> arguments, Path workingDirectory,
			@DefaultValue Map<String, String> options, @DefaultValue("true") boolean enabled, Integer parallel,
			AutoJoinProperties autoJoin) {

		@ConstructorBinding
		public Engine {
			arguments = List.copyOf(arguments);
			// in the order they were written, so that setoption goes out in that order
			options = Collections.unmodifiableMap(new LinkedHashMap<>(options));
		}

		/** An engine without a cap of its own on parallel games that joins no tournament by itself. */
		public Engine(String name, String command, List<String> arguments, Path workingDirectory,
				Map<String, String> options, boolean enabled) {
			this(name, command, arguments, workingDirectory, options, enabled, null, null);
		}

		/** An engine that joins no tournament by itself. */
		public Engine(String name, String command, List<String> arguments, Path workingDirectory,
				Map<String, String> options, boolean enabled, Integer parallel) {
			this(name, command, arguments, workingDirectory, options, enabled, parallel, null);
		}

		public Engine withEnabled(boolean changed) {
			return new Engine(name, command, arguments, workingDirectory, options, changed, parallel, autoJoin);
		}

		public Engine withOptions(Map<String, String> changed) {
			return new Engine(name, command, arguments, workingDirectory, changed, enabled, parallel, autoJoin);
		}

		public Engine withAutoJoin(AutoJoinProperties changed) {
			return new Engine(name, command, arguments, workingDirectory, options, enabled, parallel, changed);
		}

		/** The criteria it sends to a server, or {@code null} when it joins nothing by itself (F21). */
		public ch.fahsel.bestnode.protocol.AutoJoin criteria() {
			return autoJoin == null ? null : autoJoin.criteria().orElse(null);
		}

		/**
		 * The value of a UCI option as configured, found by its name in any case ({@code Threads}, {@code Hash}).
		 */
		public Optional<String> option(String optionName) {
			return options.entrySet()
				.stream()
				.filter(entry -> entry.getKey().equalsIgnoreCase(optionName))
				.map(Map.Entry::getValue)
				.findFirst();
		}
	}

	/**
	 * @param handshakeTimeout how long an engine may take for {@code uciok} and {@code readyok}
	 * @param bestmoveGrace what is added to a side's remaining time while its {@code bestmove} is waited for
	 * @param quitTimeout how long an engine may take to exit after {@code quit} before it is ended
	 */
	public record Uci(@DefaultValue("10s") Duration handshakeTimeout, @DefaultValue("1s") Duration bestmoveGrace,
			@DefaultValue("5s") Duration quitTimeout) {

		public Uci {
			positive("bestnode.uci.handshake-timeout", handshakeTimeout);
			positive("bestnode.uci.quit-timeout", quitTimeout);
			if (bestmoveGrace.isNegative()) {
				throw new IllegalArgumentException("bestnode.uci.bestmove-grace must not be negative: " + bestmoveGrace);
			}
		}

		public Uci withHandshakeTimeout(Duration changed) {
			return new Uci(changed, bestmoveGrace, quitTimeout);
		}

		private static void positive(String property, Duration value) {
			if (value.isNegative() || value.isZero()) {
				throw new IllegalArgumentException(property + " must be positive: " + value);
			}
		}
	}
}
