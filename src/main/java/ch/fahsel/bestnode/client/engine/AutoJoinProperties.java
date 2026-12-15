package ch.fahsel.bestnode.client.engine;

import ch.fahsel.bestnode.protocol.AutoJoin;
import ch.fahsel.bestnode.protocol.Variant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * {@code bestnode.engines[].auto-join}: which tournaments the engine joins by itself when they start (F21, ADR 0033 of
 * bestnode-server). The server decides; these are the engine owner's wishes. A missing value means "any". How many
 * tournaments it joins at once follows from the client's auto-join share (F22).
 *
 * @param enabled whether the engine joins tournaments by itself at all
 * @param variants {@code standard} and {@code chess960}; empty for every variant the engine can play
 * @param minSecondsPerSide the shortest estimated time per side, base + 40 × increment, in seconds
 * @param maxSecondsPerSide the longest
 * @param maxMultiPv the most MultiPV lines it searches
 * @param ponder {@code any}, {@code on} or {@code off}
 * @param formats the tournament formats, as the server names them; empty for all
 * @param maxGames the most games in one tournament
 * @param owners the users whose tournaments it joins; empty for anyone's
 * @param moveTime whether it joins tournaments with a fixed time per move (F35); {@code null} means yes
 */
public record AutoJoinProperties(boolean enabled, List<String> variants, Integer minSecondsPerSide,
		Integer maxSecondsPerSide, Integer maxMultiPv, String ponder, List<String> formats, Integer maxGames,
		List<String> owners, Boolean moveTime) {

	private static final Pattern FORMAT = Pattern.compile("[a-z][a-z-]{0,39}");

	private static final Pattern CAMEL = Pattern.compile("([a-z])([A-Z])");

	@ConstructorBinding
	public AutoJoinProperties {
		variants = variants == null ? List.of() : List.copyOf(variants);
		formats = formats == null ? List.of() : List.copyOf(formats);
		owners = owners == null ? List.of() : List.copyOf(owners);
		// YAML reads an unquoted on and off as booleans
		ponder = "true".equals(ponder) ? "on" : "false".equals(ponder) ? "off" : ponder;
	}

	/** Criteria from before F35, which join tournaments with a time per move. */
	public AutoJoinProperties(boolean enabled, List<String> variants, Integer minSecondsPerSide,
			Integer maxSecondsPerSide, Integer maxMultiPv, String ponder, List<String> formats, Integer maxGames,
			List<String> owners) {
		this(enabled, variants, minSecondsPerSide, maxSecondsPerSide, maxMultiPv, ponder, formats, maxGames, owners,
				null);
	}

	/** Whether it joins tournaments with a fixed time per move (F35). */
	public boolean joinsMoveTime() {
		return !Boolean.FALSE.equals(moveTime);
	}

	/** The criteria as the protocol carries them, or empty when the engine does not join by itself. */
	public Optional<AutoJoin> criteria() {
		if (!enabled) {
			return Optional.empty();
		}
		return Optional.of(new AutoJoin(
				variants.isEmpty() ? null : variants.stream().map(variant -> Variant.of(variant).orElse(null)).toList(),
				minSecondsPerSide, maxSecondsPerSide, maxMultiPv,
				ponder == null || ponder.isBlank() ? null : AutoJoin.Ponder.of(ponder).orElse(null),
				formats.isEmpty() ? null : formats, maxGames, owners.isEmpty() ? null : owners,
				joinsMoveTime() ? null : Boolean.FALSE));
	}

	/**
	 * The first value out of range, named by its property below {@code auto-join}, such as
	 * {@code max-games: at least 1}; checked also while the engine does not join, so that a saved file
	 * stays valid.
	 */
	public Optional<String> problem() {
		Optional<String> variant = variants.stream()
			.filter(each -> Variant.of(each).isEmpty())
			.findFirst()
			.map(each -> "variants: " + each + " is not a variant; standard or chess960");
		if (variant.isPresent()) {
			return variant;
		}
		if (ponder != null && !ponder.isBlank() && AutoJoin.Ponder.of(ponder).isEmpty()) {
			return Optional.of("ponder: any, on or off, not " + ponder);
		}
		Optional<String> format = formats.stream()
			.filter(each -> each == null || !FORMAT.matcher(each).matches())
			.findFirst()
			.map(each -> "formats: " + each + " is not a format name such as round-robin");
		if (format.isPresent()) {
			return format;
		}
		return new AutoJoin(null, minSecondsPerSide, maxSecondsPerSide, maxMultiPv, null, null, maxGames,
				owners.isEmpty() ? null : owners, null)
			.problem()
			.map(problem -> kebab(problem.substring("autoJoin.".length())));
	}

	/** Whether the criteria name Chess960, which the engine can only play with the option {@code UCI_Chess960}. */
	public boolean wantsChess960() {
		return enabled && variants.contains(Variant.CHESS960.value());
	}

	/** The criteria of an engine without any: it joins nothing by itself. */
	public static AutoJoinProperties off() {
		return new AutoJoinProperties(false, List.of(), null, null, null, null, List.of(), null, List.of());
	}

	private static String kebab(String text) {
		int colon = text.indexOf(':');
		return CAMEL.matcher(text.substring(0, colon)).replaceAll("$1-$2").toLowerCase(Locale.ROOT) + text.substring(colon);
	}
}
