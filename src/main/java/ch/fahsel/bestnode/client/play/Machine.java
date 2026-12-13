package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Limits;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The seats this client holds and what they cost its machine, by the server's rules (ADR 0019 of bestnode-server):
 * each seat one loaded and one busy engine, except that the two seats of one game cost one busy engine without
 * pondering. A seat counts from its {@code assign} to its game's {@code end}. Guards the machine against a server
 * that assigns more than the limits allow. An engine started only to read what it reports (F10) counts as one
 * loaded engine while it runs. One per client, because readings and games of all connections share the machine;
 * every seat and reading is given back when its subscription ends. The limits are asked for at each check, so a
 * change in the web UI applies at once.
 */
final class Machine {

	private final MachineLimits source;

	private final Map<UUID, Game> games = new HashMap<>();

	private final Set<Object> readings = new HashSet<>();

	Machine(MachineLimits source) {
		this.source = source;
	}

	/** Takes a loaded slot for reading an engine, if one is free. */
	synchronized boolean takeReading(Object reading) {
		if (loaded() + 1 > source.limits().loaded()) {
			return false;
		}
		return readings.add(reading);
	}

	synchronized void releaseReading(Object reading) {
		readings.remove(reading);
	}

	synchronized Load load() {
		Limits limits = source.limits();
		return new Load(loaded(), busy(), limits.loaded(), limits.busy());
	}

	/**
	 * Takes a seat if it fits the limits and the engine's own cap on parallel games (F20).
	 *
	 * @param engine the engine that plays the seat
	 * @param parallel how many games the engine may play at once, {@code null} for no cap of its own
	 * @return why it does not fit, or {@code null} when it was taken
	 */
	synchronized String take(UUID gameId, Color color, boolean ponder, String engine, Integer parallel) {
		Game before = games.get(gameId);
		Map<Color, String> seats = new EnumMap<>(Color.class);
		if (before != null) {
			seats.putAll(before.seats());
		}
		if (seats.putIfAbsent(color, engine) != null) {
			return "the seat is already taken";
		}
		if (parallel != null && games(engine, gameId) >= parallel) {
			return "over the engine's parallel games: " + parallel;
		}
		Limits limits = source.limits();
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
		Map<Color, String> seats = new EnumMap<>(Color.class);
		seats.putAll(game.seats());
		seats.remove(color);
		if (seats.isEmpty()) {
			games.remove(gameId);
		}
		else {
			games.put(gameId, new Game(seats, game.ponder()));
		}
	}

	/** The games the engine plays now, each counted once (F20). */
	synchronized int games(String engine) {
		return games(engine, null);
	}

	private int games(String engine, UUID except) {
		return (int) games.entrySet()
			.stream()
			.filter(entry -> !entry.getKey().equals(except) && entry.getValue().seats().containsValue(engine))
			.count();
	}

	synchronized int loaded() {
		return games.values().stream().mapToInt(Game::loaded).sum() + readings.size();
	}

	synchronized int busy() {
		return games.values().stream().mapToInt(Game::busy).sum();
	}

	/** A game's seats on this machine, by colour, with the engine that plays each. */
	private record Game(Map<Color, String> seats, boolean ponder) {

		int loaded() {
			return seats.size();
		}

		int busy() {
			return seats.size() == 2 && !ponder ? 1 : seats.size();
		}
	}
}
