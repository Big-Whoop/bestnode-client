package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Limits;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The seats this client holds and what they cost its machine, by the server's rules (ADR 0019 of bestnode-server):
 * each seat one loaded and one busy engine, except that the two seats of one game cost one busy engine without
 * pondering. A seat counts from its {@code assign} to its game's {@code end}. Guards the machine against a server
 * that assigns more than the limits allow. One per connection, created inside its subscription.
 */
final class Machine {

	private final Limits limits;

	private final Map<UUID, Game> games = new HashMap<>();

	Machine(Limits limits) {
		this.limits = limits;
	}

	/**
	 * Takes a seat if it fits the limits.
	 *
	 * @return why it does not fit, or {@code null} when it was taken
	 */
	synchronized String take(UUID gameId, Color color, boolean ponder) {
		Game before = games.get(gameId);
		Set<Color> seats = before == null ? EnumSet.noneOf(Color.class) : EnumSet.copyOf(before.seats());
		if (!seats.add(color)) {
			return "the seat is already taken";
		}
		var after = new Game(seats, ponder);
		int loaded = loaded() - (before == null ? 0 : before.loaded()) + after.loaded();
		int busy = busy() - (before == null ? 0 : before.busy()) + after.busy();
		if (loaded > limits.loaded() || busy > limits.busy()) {
			return "over the client's limits: " + loaded + " loaded and " + busy + " busy engines, "
					+ limits.loaded() + " and " + limits.busy() + " allowed";
		}
		games.put(gameId, after);
		return null;
	}

	/** Gives a seat back; nothing if it is not held. */
	synchronized void release(UUID gameId, Color color) {
		Game game = games.get(gameId);
		if (game == null) {
			return;
		}
		Set<Color> seats = EnumSet.noneOf(Color.class);
		seats.addAll(game.seats());
		seats.remove(color);
		if (seats.isEmpty()) {
			games.remove(gameId);
		}
		else {
			games.put(gameId, new Game(seats, game.ponder()));
		}
	}

	synchronized int loaded() {
		return games.values().stream().mapToInt(Game::loaded).sum();
	}

	synchronized int busy() {
		return games.values().stream().mapToInt(Game::busy).sum();
	}

	private record Game(Set<Color> seats, boolean ponder) {

		int loaded() {
			return seats.size();
		}

		int busy() {
			return seats.size() == 2 && !ponder ? 1 : seats.size();
		}
	}
}
