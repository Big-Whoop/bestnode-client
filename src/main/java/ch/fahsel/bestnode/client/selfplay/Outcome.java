package ch.fahsel.bestnode.client.selfplay;

/**
 * The end of a game.
 *
 * @param result {@code 1-0}, {@code 0-1} or {@code 1/2-1/2}
 * @param termination how it ended
 * @param reason in words, for the log: checkmate, stalemate, black played e7e9 ...
 */
public record Outcome(String result, Termination termination, String reason) {

	public static Outcome win(Color winner, Termination termination, String reason) {
		return new Outcome(winner == Color.WHITE ? "1-0" : "0-1", termination, reason);
	}

	public static Outcome draw(String reason) {
		return new Outcome("1/2-1/2", Termination.NORMAL, reason);
	}
}
