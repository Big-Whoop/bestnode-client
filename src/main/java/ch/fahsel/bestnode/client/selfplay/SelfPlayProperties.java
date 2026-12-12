package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.engine.Fen;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code bestnode.selfplay.*}: one game between two configured engines on this machine, then the client exits.
 *
 * @param enabled whether the client plays the game when it starts
 * @param white the configured name of the engine that plays white
 * @param black the configured name of the engine that plays black, often the same
 * @param time each side's time for the game
 * @param increment added to a side's time after each of its moves
 * @param startFen the position the game starts from, {@code null} for the start position
 * @param pgnDirectory where the game is written
 */
@ConfigurationProperties("bestnode.selfplay")
public record SelfPlayProperties(boolean enabled, String white, String black, @DefaultValue("60s") Duration time,
		@DefaultValue("1s") Duration increment, String startFen, @DefaultValue("games") Path pgnDirectory) {

	public SelfPlayProperties {
		if (time.isNegative() || time.isZero()) {
			throw new IllegalArgumentException("bestnode.selfplay.time must be positive: " + time);
		}
		if (increment.isNegative()) {
			throw new IllegalArgumentException("bestnode.selfplay.increment must not be negative: " + increment);
		}
		if (startFen != null && !startFen.isBlank()) {
			try {
				new Fen(startFen);
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException("bestnode.selfplay.start-fen: " + ex.getMessage(), ex);
			}
		}
		if (enabled && (white == null || white.isBlank() || black == null || black.isBlank())) {
			throw new IllegalArgumentException("bestnode.selfplay.white and bestnode.selfplay.black name the engines");
		}
	}

	/** The position the game starts from. */
	public Fen start() {
		return startFen == null || startFen.isBlank() ? Fen.START : new Fen(startFen);
	}
}
