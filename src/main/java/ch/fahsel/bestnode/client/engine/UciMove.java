package ch.fahsel.bestnode.client.engine;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A move in UCI notation: from square, to square, and the piece a pawn promotes to. Whether it is legal is
 * for the rules to decide.
 *
 * @param value for example {@code e2e4} or {@code e7e8q}
 */
public record UciMove(String value) {

	private static final Pattern NOTATION = Pattern.compile("[a-h][1-8][a-h][1-8][qrbn]?");

	public UciMove {
		if (!NOTATION.matcher(value).matches()) {
			throw new IllegalArgumentException("Not a move in UCI notation: " + value);
		}
	}

	/** The move, if the text is one in UCI notation. */
	public static Optional<UciMove> parse(String text) {
		return NOTATION.matcher(text).matches() ? Optional.of(new UciMove(text)) : Optional.empty();
	}

	@Override
	public String toString() {
		return value;
	}
}
