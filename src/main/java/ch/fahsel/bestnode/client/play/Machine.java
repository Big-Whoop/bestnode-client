package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Footprint;
import ch.fahsel.bestnode.protocol.Limits;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The seats this client holds and what they cost its machine, by the server's rule (F22, ADR 0035 of
 * bestnode-server): a game's memory is the sum of its seats' footprints here; its threads the sum when it ponders,
 * the larger of the two when it does not, as the seats then take turns. Seats of entries that joined by themselves
 * also count against the auto-join share. A seat counts from its {@code assign} to its game's {@code end}. Guards the
 * machine against a server that assigns more than the limits allow. One per client, because the games of all
 * connections share the machine; every seat is given back when its subscription ends.
 */
final class Machine {

	private static final Footprint NOTHING = new Footprint(0, 0);

	private final MachineLimits source;

	private final Map<UUID, Game> games = new HashMap<>();

	Machine(MachineLimits source) {
		this.source = source;
	}

	synchronized Load load() {
		Limits limits = source.limits();
		Footprint used = used(false);
		Footprint auto = used(true);
		Footprint share = limits.autoJoined();
		return new Load(used.threads(), used.memoryMb(), auto.threads(), auto.memoryMb(), limits.threads(),
				limits.memoryMb(), share.threads(), share.memoryMb());
	}

	/**
	 * Takes a seat if its game still fits the limits, and the auto-join share for a seat of an entry that joined by
	 * itself.
	 *
	 * @param footprint what one process of the engine uses
	 * @param auto whether the seat's entry joined its tournament by itself
	 * @return why it does not fit, or {@code null} when it was taken
	 */
	synchronized String take(UUID gameId, Color color, boolean ponder, String engine, Footprint footprint,
			boolean auto) {
		Game before = games.get(gameId);
		Map<Color, Seat> seats = new EnumMap<>(Color.class);
		if (before != null) {
			seats.putAll(before.seats());
		}
		if (seats.putIfAbsent(color, new Seat(engine, footprint, auto)) != null) {
			return "the seat is already taken";
		}
		Game after = new Game(seats, ponder);
		Limits limits = source.limits();
		Footprint all = minus(used(false), before, false).plus(after.cost(false));
		if (all.threads() > limits.threads() || all.memoryMb() > limits.memoryMb()) {
			return "over the client's limits: " + all.threads() + " threads and " + all.memoryMb() + " MB, "
					+ limits.threads() + " and " + limits.memoryMb() + " MB allowed";
		}
		Footprint share = limits.autoJoined();
		Footprint joined = minus(used(true), before, true).plus(after.cost(true));
		if (auto && (joined.threads() > share.threads() || joined.memoryMb() > share.memoryMb())) {
			return "over the client's auto-join share: " + joined.threads() + " threads and " + joined.memoryMb()
					+ " MB, " + share.threads() + " and " + share.memoryMb() + " MB allowed";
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
		Map<Color, Seat> seats = new EnumMap<>(Color.class);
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
		return (int) games.values()
			.stream()
			.filter(game -> game.seats().values().stream().anyMatch(seat -> seat.engine().equals(engine)))
			.count();
	}

	private Footprint used(boolean autoOnly) {
		return games.values().stream().map(game -> game.cost(autoOnly)).reduce(NOTHING, Footprint::plus);
	}

	private static Footprint minus(Footprint used, Game before, boolean autoOnly) {
		if (before == null) {
			return used;
		}
		Footprint cost = before.cost(autoOnly);
		return new Footprint(used.threads() - cost.threads(), used.memoryMb() - cost.memoryMb());
	}

	/** One seat: the engine that plays it, what one process of it uses, and whether its entry joined by itself. */
	private record Seat(String engine, Footprint footprint, boolean auto) {
	}

	/** A game's seats on this machine, by colour. */
	private record Game(Map<Color, Seat> seats, boolean ponder) {

		/** What the game costs this machine, or what its auto-joined seats cost. */
		Footprint cost(boolean autoOnly) {
			int threads = 0;
			long memory = 0;
			for (Seat seat : seats.values()) {
				if (autoOnly && !seat.auto()) {
					continue;
				}
				memory += seat.footprint().memoryMb();
				threads = ponder ? threads + seat.footprint().threads() : Math.max(threads, seat.footprint().threads());
			}
			return new Footprint(threads, memory);
		}
	}
}
