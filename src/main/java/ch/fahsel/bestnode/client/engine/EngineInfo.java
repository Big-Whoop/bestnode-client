package ch.fahsel.bestnode.client.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What an engine told about itself between {@code uci} and {@code uciok}.
 *
 * @param name its {@code id name}, empty if it sent none
 * @param author its {@code id author}, empty if it sent none
 * @param options its options, in the order it reported them
 */
public record EngineInfo(String name, String author, List<UciOption> options) {

	private static final Logger LOG = LoggerFactory.getLogger(EngineInfo.class);

	public EngineInfo {
		options = List.copyOf(options);
	}

	/** The option with this name, ignoring case as UCI does. */
	public Optional<UciOption> option(String optionName) {
		return options.stream().filter(option -> option.name().equalsIgnoreCase(optionName.strip())).findFirst();
	}

	/**
	 * Reads the lines an engine wrote up to {@code uciok}. Lines that are neither {@code id} nor {@code option}
	 * are ignored; an {@code option} line that cannot be read is logged and skipped.
	 */
	public static EngineInfo parse(List<String> lines) {
		String name = "";
		String author = "";
		List<UciOption> options = new ArrayList<>();
		for (String line : lines) {
			String stripped = line.strip();
			if (stripped.startsWith("id name ")) {
				name = stripped.substring("id name ".length()).strip();
			}
			else if (stripped.startsWith("id author ")) {
				author = stripped.substring("id author ".length()).strip();
			}
			else if (stripped.startsWith("option ")) {
				Optional<UciOption> option = UciOptionParser.parse(stripped);
				if (option.isPresent()) {
					options.add(option.get());
				}
				else {
					LOG.warn("Skipping an option line that cannot be read: {}", stripped);
				}
			}
		}
		return new EngineInfo(name, author, options);
	}
}
