package ch.fahsel.bestnode.client.engine;

import java.util.regex.Pattern;

/**
 * A position in Forsyth-Edwards Notation, checked for its syntax: six fields, eight ranks of eight squares,
 * one king per side, side to move, castling rights, en passant square and the two counters. Whether the
 * position is reachable is not checked. A Chess960 FEN (F14) may name castling rooks by their files (X-FEN and
 * Shredder-FEN) and is never sent as {@code startpos}; engines get it as Shredder-FEN ({@link #shredder()}).
 *
 * @param value the FEN, its fields separated by one space
 * @param chess960 whether the position is played by the Chess960 rules
 */
public record Fen(String value, boolean chess960) {

	private static final Pattern RANK = Pattern.compile("[pnbrqkPNBRQK1-8]+");

	private static final Pattern CASTLING = Pattern.compile("-|K?Q?k?q?");

	private static final Pattern CASTLING_960 = Pattern.compile("-|(?=[KQA-Hkqa-h])[KQA-H]{0,2}[kqa-h]{0,2}");

	private static final Pattern EN_PASSANT = Pattern.compile("-|[a-h][36]");

	private static final Pattern COUNTER = Pattern.compile("\\d{1,4}");

	/** The start position. After the patterns, which its construction needs. */
	public static final Fen START = new Fen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");

	/** A position by the standard rules. */
	public Fen(String value) {
		this(value, false);
	}

	public Fen {
		String[] fields = value.strip().split(" ", -1);
		if (fields.length != 6) {
			throw invalid(value, "it needs six fields separated by one space");
		}
		String[] ranks = fields[0].split("/", -1);
		if (ranks.length != 8) {
			throw invalid(value, "it needs eight ranks");
		}
		for (String rank : ranks) {
			if (!RANK.matcher(rank).matches() || squares(rank) != 8) {
				throw invalid(value, "rank " + rank + " does not have eight squares");
			}
		}
		if (count(fields[0], 'K') != 1 || count(fields[0], 'k') != 1) {
			throw invalid(value, "each side needs one king");
		}
		if (!fields[1].equals("w") && !fields[1].equals("b")) {
			throw invalid(value, "the side to move is w or b");
		}
		if (fields[2].isEmpty() || !(chess960 ? CASTLING_960 : CASTLING).matcher(fields[2]).matches()) {
			throw invalid(value, chess960 ? "castling rights are -, from KQkq or rook files" : "castling rights are - or from KQkq");
		}
		if (!EN_PASSANT.matcher(fields[3]).matches()) {
			throw invalid(value, "the en passant square is - or on rank 3 or 6");
		}
		if (!COUNTER.matcher(fields[4]).matches() || !COUNTER.matcher(fields[5]).matches()
				|| Integer.parseInt(fields[5]) < 1) {
			throw invalid(value, "the move counters are numbers, the full move from 1");
		}
		value = String.join(" ", fields);
	}

	/** Whether this is the standard start position, which is sent as {@code startpos}; never in Chess960. */
	public boolean isStart() {
		return equals(START);
	}

	/**
	 * This position with castling rights named by the rooks' files (Shredder-FEN), as a Chess960 position is
	 * sent to engines: {@code K} and {@code Q} become the file of the outermost rook on that side of the king on
	 * its home rank, {@code k} and {@code q} likewise for black. Unambiguous, and some engines (pawnocchio 2.0.1)
	 * forget {@code UCI_Chess960} when a FEN has {@code KQkq}. A standard position, or a right without such a
	 * rook, stays as it is.
	 */
	public Fen shredder() {
		if (!chess960) {
			return this;
		}
		String[] fields = value.split(" ");
		String[] ranks = fields[0].split("/");
		String white = expand(ranks[7]);
		String black = expand(ranks[0]);
		StringBuilder castling = new StringBuilder();
		for (char right : fields[2].toCharArray()) {
			castling.append(switch (right) {
				case 'K' -> rookFile(white, 'K', 'R', true, right);
				case 'Q' -> rookFile(white, 'K', 'R', false, right);
				case 'k' -> Character.toLowerCase(rookFile(black, 'k', 'r', true, right));
				case 'q' -> Character.toLowerCase(rookFile(black, 'k', 'r', false, right));
				default -> right;
			});
		}
		fields[2] = castling.toString();
		return new Fen(String.join(" ", fields), true);
	}

	@Override
	public String toString() {
		return value;
	}

	/** The rank as eight characters, a dot for an empty square. */
	private static String expand(String rank) {
		StringBuilder squares = new StringBuilder(8);
		for (char c : rank.toCharArray()) {
			squares.append(Character.isDigit(c) ? ".".repeat(c - '0') : String.valueOf(c));
		}
		return squares.toString();
	}

	/** The upper-case file of the outermost rook on one side of the king, or the right itself without one. */
	private static char rookFile(String rank, char king, char rook, boolean kingside, char right) {
		int kingFile = rank.indexOf(king);
		if (kingFile < 0) {
			return right;
		}
		int file = kingside ? rank.lastIndexOf(rook) : rank.indexOf(rook);
		boolean onThatSide = kingside ? file > kingFile : file >= 0 && file < kingFile;
		return onThatSide ? (char) ('A' + file) : right;
	}

	private static int squares(String rank) {
		return rank.chars().map(c -> Character.isDigit(c) ? c - '0' : 1).sum();
	}

	private static long count(String placement, char piece) {
		return placement.chars().filter(c -> c == piece).count();
	}

	private static IllegalArgumentException invalid(String value, String reason) {
		return new IllegalArgumentException("Not a FEN, " + reason + ": " + value);
	}
}
