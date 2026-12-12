package ch.fahsel.bestnode.client.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Reads one {@code option name <name> type <type> [default <x>] [min <m>] [max <n>] [var <v>]...} line. Names,
 * defaults and vars may contain spaces: a value runs up to the next keyword.
 */
final class UciOptionParser {

	private static final Set<String> KEYWORDS = Set.of("name", "type", "default", "min", "max", "var");

	private UciOptionParser() {
	}

	static Optional<UciOption> parse(String line) {
		List<String> tokens = List.of(line.strip().split("\\s+"));
		if (tokens.isEmpty() || !tokens.getFirst().equals("option")) {
			return Optional.empty();
		}
		String name = null;
		String type = null;
		String defaultValue = null;
		String min = null;
		String max = null;
		List<String> vars = new ArrayList<>();
		int i = 1;
		while (i < tokens.size()) {
			String keyword = tokens.get(i);
			if (!KEYWORDS.contains(keyword)) {
				return Optional.empty();
			}
			int end = i + 1;
			while (end < tokens.size() && !endsValue(keyword, tokens.get(end))) {
				end++;
			}
			String value = String.join(" ", tokens.subList(i + 1, end));
			switch (keyword) {
				case "name" -> name = value;
				case "type" -> type = value;
				case "default" -> defaultValue = value.equals("<empty>") ? "" : value;
				case "min" -> min = value;
				case "max" -> max = value;
				default -> vars.add(value);
			}
			i = end;
		}
		if (name == null || name.isEmpty() || type == null) {
			return Optional.empty();
		}
		return option(name, type, defaultValue, min, max, vars);
	}

	private static Optional<UciOption> option(String name, String type, String defaultValue, String min, String max,
			List<String> vars) {
		String value = defaultValue == null ? "" : defaultValue;
		try {
			return Optional.ofNullable(switch (type) {
				case "check" -> new UciOption.Check(name, Boolean.parseBoolean(value));
				case "spin" -> min == null || max == null ? null
						: new UciOption.Spin(name, Long.parseLong(value), Long.parseLong(min), Long.parseLong(max));
				case "combo" -> vars.isEmpty() ? null : new UciOption.Combo(name, value, vars);
				case "button" -> new UciOption.Button(name);
				case "string" -> new UciOption.Text(name, value);
				default -> null;
			});
		}
		catch (NumberFormatException ex) {
			return Optional.empty();
		}
	}

	/** A name runs up to {@code type}, since it may contain another keyword; every other value up to any keyword. */
	private static boolean endsValue(String keyword, String token) {
		return keyword.equals("name") ? token.equals("type") : KEYWORDS.contains(token);
	}
}
