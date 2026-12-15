package ch.fahsel.bestnode.client.engine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the UCI lines the client sends, from typed and checked values only. Nothing that arrives from
 * elsewhere goes into a line as it came.
 */
public final class UciCommands {

	private UciCommands() {
	}

	/**
	 * The {@code setoption} lines for the wanted values: only options the engine reported, under the name it
	 * reported, with values that fit their type.
	 *
	 * @throws IllegalArgumentException naming the first option that is unknown or whose value does not fit
	 */
	public static List<String> setOptions(EngineInfo engine, Map<String, String> wanted) {
		List<String> lines = new ArrayList<>();
		wanted.forEach((name, value) -> {
			UciOption option = engine.option(name)
				.orElseThrow(() -> new IllegalArgumentException("The engine reports no option " + name + ", it has "
						+ engine.options().stream().map(UciOption::name).collect(Collectors.joining(", "))));
			lines.add("setoption name " + option.name() + " value " + option.value(value));
		});
		return List.copyOf(lines);
	}

	/** {@code position startpos|fen <fen> [moves ...]}; a Chess960 FEN as Shredder-FEN ({@link Fen#shredder()}). */
	public static String position(Fen start, List<UciMove> moves) {
		StringBuilder line = new StringBuilder(
				start.isStart() ? "position startpos" : "position fen " + start.shredder().value());
		if (!moves.isEmpty()) {
			line.append(" moves ");
			line.append(moves.stream().map(UciMove::value).collect(Collectors.joining(" ")));
		}
		return line.toString();
	}

	/** {@code go wtime <ms> btime <ms> winc <ms> binc <ms>}; a negative time is sent as 0. */
	public static String go(Duration whiteTime, Duration blackTime, Duration whiteIncrement, Duration blackIncrement) {
		return "go wtime " + millis(whiteTime) + " btime " + millis(blackTime) + " winc " + millis(whiteIncrement)
				+ " binc " + millis(blackIncrement);
	}

	/** {@code go ponder wtime <ms> btime <ms> winc <ms> binc <ms>}; a negative time is sent as 0. */
	public static String goPonder(Duration whiteTime, Duration blackTime, Duration whiteIncrement,
			Duration blackIncrement) {
		return "go ponder" + go(whiteTime, blackTime, whiteIncrement, blackIncrement).substring("go".length());
	}

	/**
	 * {@code go wtime <ms> btime <ms> winc <ms> binc <ms>} with {@code movestogo <n>} in a stage with moves, or
	 * {@code go movetime <ms>} with a time per move (F35); a negative time is sent as 0.
	 */
	public static String go(Duration whiteTime, Duration blackTime, Duration whiteIncrement, Duration blackIncrement,
			Integer movesToGo, Duration moveTime) {
		if (moveTime != null) {
			return "go movetime " + millis(moveTime);
		}
		String clock = go(whiteTime, blackTime, whiteIncrement, blackIncrement);
		return movesToGo == null ? clock : clock + " movestogo " + Math.max(1, movesToGo);
	}

	/** {@link #go(Duration, Duration, Duration, Duration, Integer, Duration)} as {@code go ponder ...} (F35). */
	public static String goPonder(Duration whiteTime, Duration blackTime, Duration whiteIncrement,
			Duration blackIncrement, Integer movesToGo, Duration moveTime) {
		return "go ponder" + go(whiteTime, blackTime, whiteIncrement, blackIncrement, movesToGo, moveTime)
			.substring("go".length());
	}

	private static long millis(Duration duration) {
		return Math.max(0, duration.toMillis());
	}
}
