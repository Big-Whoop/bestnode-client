package ch.fahsel.bestnode.client.engine;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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

	/** The longest name an engine is shown under (F23), as the server accepts it. */
	public static final int MAX_DISPLAY_NAME = 40;

	public EngineProperties {
		engines = checked(engines);
	}

	/**
	 * The engines, checked: names and commands set, names unique, display names valid and unique ignoring case.
	 *
	 * @throws IllegalArgumentException naming the property that is wrong
	 */
	public static List<Engine> checked(List<Engine> engines) {
		List<Engine> copy = List.copyOf(engines);
		Set<String> names = new HashSet<>();
		Set<String> displayNames = new HashSet<>();
		for (int i = 0; i < copy.size(); i++) {
			Engine engine = copy.get(i);
			if (engine.name() == null || engine.name().isBlank()) {
				throw new IllegalArgumentException("bestnode.engines[" + i + "].name must not be blank");
			}
			if (engine.command() == null || engine.command().isBlank()) {
				throw new IllegalArgumentException("bestnode.engines[" + i + "].command must not be blank");
			}
			if (!names.add(engine.name())) {
				throw new IllegalArgumentException(
						"bestnode.engines[" + i + "].name: " + engine.name() + " is configured twice");
			}
			if (engine.displayName() != null) {
				String problem = displayNameProblem(engine.displayName());
				if (problem != null) {
					throw new IllegalArgumentException("bestnode.engines[" + i + "].display-name " + problem);
				}
				if (!displayNames.add(engine.displayName().toLowerCase(Locale.ROOT))) {
					throw new IllegalArgumentException("bestnode.engines[" + i + "].display-name: " + engine.displayName()
							+ " is given to another engine too");
				}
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

	/**
	 * What is wrong with a display name (F23), or {@code null}: at most {@value #MAX_DISPLAY_NAME} characters, none of
	 * them a control character, not blank.
	 */
	public static String displayNameProblem(String displayName) {
		if (displayName.isBlank()) {
			return "must not be blank";
		}
		if (displayName.length() > MAX_DISPLAY_NAME) {
			return "must be at most " + MAX_DISPLAY_NAME + " characters: " + displayName;
		}
		if (displayName.chars().anyMatch(Character::isISOControl)) {
			return "must not contain control characters";
		}
		return null;
	}

	/** The engine with this name, if one is configured. */
	public Optional<Engine> engine(String name) {
		return engines.stream().filter(engine -> engine.name().equals(name)).findFirst();
	}

	/**
	 * One engine.
	 *
	 * @param name the engine's key (F23): unique, never changed once the engine was added, used in the protocol, the
	 *        local API and file names; not shown
	 * @param command the executable
	 * @param arguments its arguments
	 * @param workingDirectory where it runs, {@code null} for the client's own
	 * @param options the UCI options to set, by name; a name with spaces or underscores is written in brackets,
	 *        {@code "[Skill Level]": 10}
	 * @param enabled whether it plays; a disabled engine is neither announced nor started for a game (F10)
	 * @param autoJoin which tournaments it joins by itself, or {@code null} for none (F21)
	 * @param displayName the name its owner gave it, or {@code null} to show it under its UCI name (F23)
	 * @param footprint what one process of it used when it was last measured, or {@code null} before (F22)
	 * @param catalogue the catalogue entry it was installed from, or {@code null} for an engine added by hand (F25)
	 */
	public record Engine(String name, String command, @DefaultValue List<String> arguments, Path workingDirectory,
			@DefaultValue Map<String, String> options, @DefaultValue("true") boolean enabled,
			AutoJoinProperties autoJoin, String displayName, FootprintProperties footprint, CatalogueEntry catalogue) {

		@ConstructorBinding
		public Engine {
			arguments = List.copyOf(arguments);
			displayName = displayName == null || displayName.isBlank() ? null : displayName.strip();
			// in the order they were written, so that setoption goes out in that order
			options = Collections.unmodifiableMap(new LinkedHashMap<>(options));
		}

		/** An engine that joins no tournament by itself and was never measured. */
		public Engine(String name, String command, List<String> arguments, Path workingDirectory,
				Map<String, String> options, boolean enabled) {
			this(name, command, arguments, workingDirectory, options, enabled, null, null, null, null);
		}

		/** An engine without a display name that was never measured. */
		public Engine(String name, String command, List<String> arguments, Path workingDirectory,
				Map<String, String> options, boolean enabled, AutoJoinProperties autoJoin) {
			this(name, command, arguments, workingDirectory, options, enabled, autoJoin, null, null, null);
		}

		/** An engine without a display name that was never measured, installed from the catalogue (F25). */
		public Engine(String name, String command, Map<String, String> options, CatalogueEntry catalogue) {
			this(name, command, List.of(), null, options, true, null, null, null, catalogue);
		}

		public Engine withEnabled(boolean changed) {
			return new Engine(name, command, arguments, workingDirectory, options, changed, autoJoin, displayName,
					footprint, catalogue);
		}

		public Engine withOptions(Map<String, String> changed) {
			return new Engine(name, command, arguments, workingDirectory, changed, enabled, autoJoin, displayName,
					footprint, catalogue);
		}

		public Engine withDisplayName(String changed) {
			return new Engine(name, command, arguments, workingDirectory, options, enabled, autoJoin, changed, footprint,
					catalogue);
		}

		public Engine withAutoJoin(AutoJoinProperties changed) {
			return new Engine(name, command, arguments, workingDirectory, options, enabled, changed, displayName,
					footprint, catalogue);
		}

		public Engine withFootprint(FootprintProperties changed) {
			return new Engine(name, command, arguments, workingDirectory, options, enabled, autoJoin, displayName,
					changed, catalogue);
		}

		/** With another command and catalogue entry: an update or a step back of a catalogue engine (F25). */
		public Engine withCatalogue(String changedCommand, CatalogueEntry changed) {
			return new Engine(name, changedCommand, arguments, workingDirectory, options, enabled, autoJoin, displayName,
					null, changed);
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
