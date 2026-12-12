package ch.fahsel.bestnode.client.selfplay;

/** A side of the board. */
public enum Color {

	WHITE, BLACK;

	public Color opponent() {
		return this == WHITE ? BLACK : WHITE;
	}

	@Override
	public String toString() {
		return this == WHITE ? "white" : "black";
	}
}
