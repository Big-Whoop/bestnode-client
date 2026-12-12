package ch.fahsel.bestnode.client.selfplay;

import java.time.Duration;

/**
 * Both sides' remaining time, and the increment each gets after a move.
 *
 * @param white white's remaining time
 * @param black black's remaining time
 * @param increment added after each move
 */
public record Clocks(Duration white, Duration black, Duration increment) {

	public static Clocks start(Duration time, Duration increment) {
		return new Clocks(time, time, increment);
	}

	public Duration remaining(Color side) {
		return side == Color.WHITE ? white : black;
	}

	/** The clocks after the side moved: what it used taken off, the increment added. */
	public Clocks after(Color side, Duration used) {
		Duration left = remaining(side).minus(used).plus(increment);
		return side == Color.WHITE ? new Clocks(left, black, increment) : new Clocks(white, left, increment);
	}

	@Override
	public String toString() {
		return "white " + format(white) + ", black " + format(black);
	}

	static String format(Duration duration) {
		return String.format("%d:%02d.%d", duration.toMinutes(), duration.toSecondsPart(), duration.toMillisPart() / 100);
	}
}
