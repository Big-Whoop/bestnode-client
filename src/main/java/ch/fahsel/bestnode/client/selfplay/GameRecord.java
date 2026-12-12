package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.engine.Fen;
import ch.fahsel.bestnode.client.engine.UciMove;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * A game that has ended, with what the PGN needs.
 *
 * @param white the configured name of white's engine
 * @param black the configured name of black's engine
 * @param whiteEngine the {@code id name} white's engine reported
 * @param blackEngine the {@code id name} black's engine reported
 * @param started when the game started
 * @param time each side's time at the start
 * @param increment the increment per move
 * @param start the start position
 * @param moves the moves in UCI notation
 * @param san the same moves in SAN
 * @param outcome how it ended
 */
public record GameRecord(String white, String black, String whiteEngine, String blackEngine, ZonedDateTime started,
		Duration time, Duration increment, Fen start, List<UciMove> moves, List<String> san, Outcome outcome) {

	public GameRecord {
		moves = List.copyOf(moves);
		san = List.copyOf(san);
	}
}
