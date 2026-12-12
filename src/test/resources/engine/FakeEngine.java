import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.move.Move;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Random;

/**
 * A UCI engine for the tests, started with the single-file source launcher and chesslib on the class path:
 * {@code java -cp chesslib.jar FakeEngine.java [flags]}. It plays random legal moves, a mate when it has one,
 * and misbehaves when told to:
 *
 * <ul>
 * <li>{@code --pid-file <path>}: appends its pid, and the pid of a child it starts, to the file</li>
 * <li>{@code --log <path>}: appends every line it receives to the file</li>
 * <li>{@code --seed <n>}: the seed of its moves</li>
 * <li>{@code --child <path of this file>}: starts a child process that sleeps</li>
 * <li>{@code --silent-handshake}: never answers {@code uci}</li>
 * <li>{@code --no-readyok}: never answers {@code isready}</li>
 * <li>{@code --late-after <n>}: after n moves, thinks forever</li>
 * <li>{@code --slow <ms>}: takes this long for every move</li>
 * <li>{@code --infos <n>}: writes n {@code info} lines, spread over the time {@code --slow} gives a move, one per
 * line of the {@code MultiPV} option</li>
 * <li>{@code --illegal-after <n>}: after n moves, plays a1a1</li>
 * <li>{@code --exit-after <n>}: after n moves, exits instead of moving</li>
 * <li>{@code --ponder}: names a ponder move after {@code bestmove}; {@code go ponder} thinks, writing an
 * {@code info} line every 20 ms, until {@code ponderhit} (then searches as for {@code go}) or {@code stop} (then
 * answers at once)</li>
 * <li>{@code --without <option>}: does not report this option</li>
 * <li>{@code --ignore-quit}: stays after {@code quit} and the end of its input</li>
 * <li>{@code --sleep}: only sleeps, as the child does</li>
 * </ul>
 */
public class FakeEngine {

	private static final String[] OPTIONS = {
			"option name Debug Log File type string default <empty>",
			"option name Threads type spin default 1 min 1 max 1024",
			"option name Hash type spin default 16 min 1 max 33554432",
			"option name Clear Hash type button",
			"option name Ponder type check default false",
			"option name MultiPV type spin default 1 min 1 max 256",
			"option name Skill Level type spin default 20 min 0 max 20",
			"option name Move Overhead type spin default 10 min 0 max 5000",
			"option name UCI_Chess960 type check default false",
			"option name UCI_ShowWDL type check default false",
			"option name UCI_Elo type spin default 1320 min 1320 max 3190",
			"option name SyzygyPath type string default <empty>",
			"option name Style type combo default Normal var Solid var Normal var Risky" };

	public static void main(String[] args) throws Exception {
		List<String> flags = List.of(args);
		if (flags.contains("--sleep")) {
			Thread.sleep(600_000);
			return;
		}
		Path pidFile = path(flags, "--pid-file");
		Path log = path(flags, "--log");
		Random random = new Random(number(flags, "--seed", 1));
		int lateAfter = number(flags, "--late-after", -1);
		int slow = number(flags, "--slow", 0);
		int infos = number(flags, "--infos", 0);
		int illegalAfter = number(flags, "--illegal-after", -1);
		int exitAfter = number(flags, "--exit-after", -1);
		boolean ponder = flags.contains("--ponder");
		int multiPv = 1;
		int withoutAt = flags.indexOf("--without");
		String without = withoutAt < 0 ? null : flags.get(withoutAt + 1);
		append(pidFile, Long.toString(ProcessHandle.current().pid()));
		Path self = path(flags, "--child");
		if (self != null) {
			String java = ProcessHandle.current().info().command().orElseThrow();
			Process child = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), self.toString(), "--sleep").start();
			append(pidFile, Long.toString(child.pid()));
		}
		Board board = new Board();
		int moves = 0;
		BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
		for (String line = in.readLine(); line != null; line = in.readLine()) {
			append(log, line);
			if (line.equals("uci") && !flags.contains("--silent-handshake")) {
				System.out.println("id name FakeEngine " + ProcessHandle.current().pid());
				System.out.println("id author BestNode tests");
				for (String option : OPTIONS) {
					if (without == null || !option.startsWith("option name " + without + " type")) {
						System.out.println(option);
					}
				}
				System.out.println("uciok");
			}
			else if (line.equals("isready") && !flags.contains("--no-readyok")) {
				System.out.println("readyok");
			}
			else if (line.startsWith("setoption name MultiPV value ")) {
				multiPv = Integer.parseInt(line.substring("setoption name MultiPV value ".length()).trim());
			}
			else if (line.startsWith("position ")) {
				board = position(line);
			}
			else if (line.startsWith("go ponder")) {
				String next = ponder(in, log, board, random);
				if ("ponderhit".equals(next) && slow > 0) {
					search(in, log, slow);
				}
				if (next == null || next.equals("quit")) {
					return;
				}
				answer(board, random, ponder, false);
			}
			else if (line.startsWith("go")) {
				if (moves == lateAfter) {
					Thread.sleep(600_000);
				}
				if (moves == exitAfter) {
					System.exit(3);
				}
				if (infos > 0) {
					for (int i = 1; i <= infos && !search(in, log, slow / infos); i++) {
						for (int pv = 1; pv <= multiPv; pv++) {
							System.out.println("info depth " + i + " seldepth " + (i + 2) + " multipv " + pv + " score cp "
									+ (10 * i - pv) + " nodes " + (1000 * i) + " nps 100000 time " + (slow * i / infos)
									+ " pv e2e4 e7e5");
						}
						System.out.flush();
					}
				}
				else if (slow > 0) {
					search(in, log, slow);
				}
				System.out.println("info depth 1 score cp 0 pv x");
				answer(board, random, ponder, moves == illegalAfter);
				moves++;
			}
			else if (line.equals("quit") && !flags.contains("--ignore-quit")) {
				return;
			}
			System.out.flush();
		}
		if (flags.contains("--ignore-quit")) {
			Thread.sleep(600_000);
		}
	}

	/** {@code bestmove}, with a ponder move when asked for and there is a reply. */
	private static void answer(Board board, Random random, boolean ponder, boolean illegal) {
		if (illegal) {
			System.out.println("bestmove a1a1");
			return;
		}
		String best = choose(board, random);
		String reply = null;
		if (ponder) {
			board.doMove(new Move(best, board.getSideToMove()));
			if (!board.legalMoves().isEmpty()) {
				reply = choose(board, random);
			}
			board.undoMove();
		}
		System.out.println("bestmove " + best + (reply == null ? "" : " ponder " + reply));
	}

	/** Ponders until {@code ponderhit}, {@code stop} or {@code quit}, which it returns; null at the end of input. */
	private static String ponder(BufferedReader in, Path log, Board board, Random random) throws Exception {
		for (int depth = 1;; depth++) {
			while (in.ready()) {
				String line = in.readLine();
				if (line == null) {
					return null;
				}
				append(log, line);
				if (line.equals("ponderhit") || line.equals("stop") || line.equals("quit")) {
					return line;
				}
			}
			List<Move> legal = board.legalMoves();
			System.out.println("info depth " + depth + " score cp 5 nodes " + (100 * depth) + " pv "
					+ (legal.isEmpty() ? "" : legal.get(random.nextInt(legal.size())).toString()));
			System.out.flush();
			Thread.sleep(20);
		}
	}

	/** Searches for the given time; true when {@code stop} arrived, which ends the search at once. */
	private static boolean search(BufferedReader in, Path log, int millis) throws Exception {
		long end = System.nanoTime() + millis * 1_000_000L;
		while (System.nanoTime() < end) {
			while (in.ready()) {
				String line = in.readLine();
				append(log, line);
				if ("stop".equals(line)) {
					return true;
				}
			}
			Thread.sleep(Math.min(10, Math.max(0, (end - System.nanoTime()) / 1_000_000)));
		}
		return false;
	}

	private static Board position(String line) {
		Board board = new Board();
		String[] parts = line.split(" moves ", 2);
		if (parts[0].startsWith("position fen ")) {
			board.loadFromFen(parts[0].substring("position fen ".length()));
		}
		if (parts.length == 2) {
			for (String move : parts[1].trim().split(" ")) {
				board.doMove(new Move(move, board.getSideToMove()));
			}
		}
		return board;
	}

	/** A mate if there is one, otherwise a random legal move. */
	private static String choose(Board board, Random random) {
		List<Move> legal = board.legalMoves();
		for (Move move : legal) {
			board.doMove(move);
			boolean mate = board.isMated();
			board.undoMove();
			if (mate) {
				return move.toString();
			}
		}
		return legal.get(random.nextInt(legal.size())).toString();
	}

	private static Path path(List<String> flags, String flag) {
		int i = flags.indexOf(flag);
		return i < 0 ? null : Path.of(flags.get(i + 1));
	}

	private static int number(List<String> flags, String flag, int otherwise) {
		int i = flags.indexOf(flag);
		return i < 0 ? otherwise : Integer.parseInt(flags.get(i + 1));
	}

	private static void append(Path file, String line) throws Exception {
		if (file != null) {
			Files.writeString(file, line + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
	}
}
