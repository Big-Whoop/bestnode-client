package ch.fahsel.bestnode.client.engine;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The names the engines of this client are shown under (F23): its display name, else the UCI {@code id name} cut to
 * {@value EngineProperties#MAX_DISPLAY_NAME} characters, else the executable's file name without {@code .exe}. They
 * are unique ignoring case: an engine whose default name another one already shows is numbered, {@code X (2)}, in
 * configuration order, after the display names.
 */
public final class ShownNames {

	private ShownNames() {
	}

	/**
	 * The name an engine is shown under.
	 *
	 * @param name the shown name
	 * @param collidesWith the default name it shares with another engine of this client, {@code null} when it shares
	 *        none
	 */
	public record Shown(String name, String collidesWith) {
	}

	/**
	 * The shown names of all configured engines, by key.
	 *
	 * @param idNames the UCI {@code id name} each engine reported when it was read last, empty when not read yet
	 */
	public static Map<String, Shown> of(List<EngineProperties.Engine> engines,
			Function<String, Optional<String>> idNames) {
		Set<String> taken = new HashSet<>();
		engines.stream()
			.map(EngineProperties.Engine::displayName)
			.filter(name -> name != null)
			.forEach(name -> taken.add(lower(name)));
		Map<String, Integer> defaults = new HashMap<>();
		engines.stream()
			.filter(engine -> engine.displayName() == null)
			.forEach(engine -> defaults.merge(lower(defaultName(engine, idNames)), 1, Integer::sum));
		Map<String, Shown> shown = new LinkedHashMap<>();
		for (EngineProperties.Engine engine : engines) {
			if (engine.displayName() != null) {
				shown.put(engine.name(), new Shown(engine.displayName(), null));
				continue;
			}
			String base = defaultName(engine, idNames);
			boolean shared = defaults.get(lower(base)) > 1 || taken.contains(lower(base));
			String name = base;
			for (int number = 2; !taken.add(lower(name)); number++) {
				String suffix = " (" + number + ")";
				name = cut(base, EngineProperties.MAX_DISPLAY_NAME - suffix.length()).strip() + suffix;
			}
			shown.put(engine.name(), new Shown(name, shared ? base : null));
		}
		return shown;
	}

	/** The name an engine without a display name is shown under, before it is numbered. */
	static String defaultName(EngineProperties.Engine engine, Function<String, Optional<String>> idNames) {
		return idNames.apply(engine.name())
			.map(ShownNames::printable)
			.filter(name -> !name.isEmpty())
			.map(name -> cut(name, EngineProperties.MAX_DISPLAY_NAME))
			.or(() -> Optional.ofNullable(fileName(engine.command())))
			.orElse(engine.name());
	}

	/** How an engine is named in the log: {@code <shown name> [<key>]}. */
	public static String logged(Map<String, Shown> shown, String key) {
		Shown name = shown.get(key);
		return name == null ? key : name.name() + " [" + key + "]";
	}

	private static String fileName(String command) {
		if (command == null || command.isBlank()) {
			return null;
		}
		String file = command.strip().replaceAll("^.*[\\\\/]", "");
		String name = file.toLowerCase(Locale.ROOT).endsWith(".exe") ? file.substring(0, file.length() - 4) : file;
		name = cut(printable(name), EngineProperties.MAX_DISPLAY_NAME);
		return name.isEmpty() ? null : name;
	}

	private static String printable(String text) {
		return text.codePoints()
			.filter(point -> !Character.isISOControl(point))
			.collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
			.toString()
			.strip();
	}

	private static String cut(String text, int length) {
		return text.length() <= length ? text : text.substring(0, length).strip();
	}

	private static String lower(String name) {
		return name.toLowerCase(Locale.ROOT);
	}
}
