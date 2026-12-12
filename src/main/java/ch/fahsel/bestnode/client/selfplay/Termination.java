package ch.fahsel.bestnode.client.selfplay;

/** How a game ended, as the PGN {@code Termination} tag says it. */
public enum Termination {

	NORMAL("normal"), TIME_FORFEIT("time forfeit"), RULES_INFRACTION("rules infraction"), ABANDONED("abandoned");

	private final String pgn;

	Termination(String pgn) {
		this.pgn = pgn;
	}

	public String pgn() {
		return pgn;
	}
}
