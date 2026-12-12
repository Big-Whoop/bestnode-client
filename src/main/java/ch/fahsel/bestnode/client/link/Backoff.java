package ch.fahsel.bestnode.client.link;

import java.time.Duration;

/**
 * How long the client waits before an attempt to reconnect (F06): the first at once, then 1 s, doubling to at
 * most 30 s, each with up to 20 % jitter either way.
 */
final class Backoff {

	static final Duration FIRST = Duration.ofSeconds(1);

	static final Duration MOST = Duration.ofSeconds(30);

	static final double JITTER = 0.2;

	private Backoff() {
	}

	/**
	 * The wait before an attempt.
	 *
	 * @param attempt the attempt, from 1
	 * @param random a number from 0 to 1 that picks the jitter
	 */
	static Duration before(int attempt, double random) {
		if (attempt <= 1) {
			return Duration.ZERO;
		}
		long base = Math.min(MOST.toMillis(), FIRST.toMillis() << Math.min(attempt - 2, 20));
		double factor = 1 + JITTER * (2 * random - 1);
		return Duration.ofMillis(Math.round(base * factor));
	}
}
