package ch.fahsel.bestnode.client.selfplay;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Writes a {@link GameRecord} as PGN, and names its file. */
final class Pgn {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd");

	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

	private static final int LINE_LENGTH = 80;

	private Pgn() {
	}

	/** {@code <yyyyMMdd-HHmmss>-<white>-vs-<black>.pgn}, with the names reduced to letters, digits, dot, dash and underscore. */
	static String fileName(GameRecord game) {
		return game.started().format(FILE_TIME) + "-" + safe(game.white()) + "-vs-" + safe(game.black()) + ".pgn";
	}

	/** The game as PGN, ending in a newline. */
	static String text(GameRecord game, String site) {
		StringBuilder pgn = new StringBuilder();
		tag(pgn, "Event", "BestNode self-play");
		tag(pgn, "Site", site);
		tag(pgn, "Date", game.started().format(DATE));
		tag(pgn, "Round", "-");
		tag(pgn, "White", game.white());
		tag(pgn, "Black", game.black());
		tag(pgn, "Result", game.outcome().result());
		tag(pgn, "TimeControl", seconds(game.time()) + "+" + seconds(game.increment()));
		tag(pgn, "Termination", game.outcome().termination().pgn());
		tag(pgn, "WhiteEngine", game.whiteEngine());
		tag(pgn, "BlackEngine", game.blackEngine());
		if (!game.start().isStart()) {
			tag(pgn, "SetUp", "1");
			tag(pgn, "FEN", game.start().value());
		}
		pgn.append('\n');
		wrap(pgn, movetext(game));
		return pgn.toString();
	}

	private static List<String> movetext(GameRecord game) {
		String[] fields = game.start().value().split(" ");
		boolean whiteToMove = fields[1].equals("w");
		int number = Integer.parseInt(fields[5]);
		List<String> tokens = new ArrayList<>();
		for (String move : game.san()) {
			if (whiteToMove) {
				tokens.add(number + ".");
			}
			else if (tokens.isEmpty()) {
				tokens.add(number + "...");
			}
			tokens.add(move);
			if (!whiteToMove) {
				number++;
			}
			whiteToMove = !whiteToMove;
		}
		tokens.add(game.outcome().result());
		return tokens;
	}

	private static void wrap(StringBuilder pgn, List<String> tokens) {
		int length = 0;
		for (String token : tokens) {
			if (length > 0 && length + 1 + token.length() > LINE_LENGTH) {
				pgn.append('\n');
				length = 0;
			}
			else if (length > 0) {
				pgn.append(' ');
				length++;
			}
			pgn.append(token);
			length += token.length();
		}
		pgn.append('\n');
	}

	private static void tag(StringBuilder pgn, String name, String value) {
		pgn.append('[').append(name).append(" \"").append(value.replace("\\", "\\\\").replace("\"", "\\\""))
			.append("\"]\n");
	}

	private static String seconds(Duration duration) {
		return BigDecimal.valueOf(duration.toMillis(), 3).stripTrailingZeros().toPlainString();
	}

	private static String safe(String name) {
		return name.replaceAll("[^A-Za-z0-9._-]", "_");
	}
}
