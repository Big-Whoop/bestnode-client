package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.client.engine.UciMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Info;
import ch.fahsel.bestnode.protocol.Score;
import ch.fahsel.bestnode.protocol.Wdl;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads an engine's {@code info} line into typed fields. Only the fields the protocol carries are read; a
 * line with none of them, an {@code info string}, or a line that cannot be read gives nothing. The
 * principal variation stops at the first token that is not a move in UCI notation, at most 256 moves. Lines
 * about the move searched right now ({@code currmove}) give nothing either: they would push the line with
 * score and principal variation out of a throttled interval.
 */
final class InfoParser {

	private static final Logger LOG = LoggerFactory.getLogger(InfoParser.class);

	static final int MAX_PV = 256;

	private InfoParser() {
	}

	static Optional<Info> parse(String line, UUID gameId, Color color, int ply) {
		return parse(line, gameId, color, ply, false);
	}

	/** As {@link #parse(String, UUID, Color, int)}, marked as output while pondering when {@code pondering}. */
	static Optional<Info> parse(String line, UUID gameId, Color color, int ply, boolean pondering) {
		String[] tokens = line.strip().split("\\s+");
		if (tokens.length < 2 || !tokens[0].equals("info") || tokens[1].equals("string")
				|| List.of(tokens).contains("currmove")) {
			return Optional.empty();
		}
		Integer multiPv = null;
		Integer depth = null;
		Integer selDepth = null;
		Integer cp = null;
		Integer mate = null;
		Score.Bound bound = null;
		Wdl wdl = null;
		Long nodes = null;
		Long nps = null;
		Long time = null;
		List<String> pv = new ArrayList<>();
		try {
			for (int i = 1; i < tokens.length; i++) {
				switch (tokens[i]) {
					case "multipv" -> multiPv = Integer.valueOf(tokens[++i]);
					case "depth" -> depth = Integer.valueOf(tokens[++i]);
					case "seldepth" -> selDepth = Integer.valueOf(tokens[++i]);
					case "nodes" -> nodes = Long.valueOf(tokens[++i]);
					case "nps" -> nps = Long.valueOf(tokens[++i]);
					case "time" -> time = Long.valueOf(tokens[++i]);
					case "score" -> {
						String kind = tokens[++i];
						int value = Integer.parseInt(tokens[++i]);
						if (kind.equals("cp")) {
							cp = value;
						}
						else if (kind.equals("mate")) {
							mate = value;
						}
						if (i + 1 < tokens.length && (tokens[i + 1].equals("lowerbound") || tokens[i + 1].equals("upperbound"))) {
							bound = tokens[++i].equals("lowerbound") ? Score.Bound.LOWER : Score.Bound.UPPER;
						}
					}
					case "wdl" -> wdl = new Wdl(Integer.parseInt(tokens[++i]), Integer.parseInt(tokens[++i]),
							Integer.parseInt(tokens[++i]));
					case "pv" -> {
						while (i + 1 < tokens.length && pv.size() < MAX_PV && UciMove.parse(tokens[i + 1]).isPresent()) {
							pv.add(tokens[++i]);
						}
						// the pv is the last field: whatever follows is not read
						i = tokens.length;
					}
					default -> {
						// a field the protocol does not carry
					}
				}
			}
		}
		catch (NumberFormatException | ArrayIndexOutOfBoundsException ex) {
			LOG.debug("Skipping an info line that cannot be read: {}", line);
			return Optional.empty();
		}
		if (depth == null && cp == null && mate == null && pv.isEmpty() && nodes == null) {
			LOG.debug("Skipping an info line without a field the protocol carries: {}", line);
			return Optional.empty();
		}
		Score score = cp == null && mate == null ? null : new Score(cp, mate, bound, wdl);
		return Optional.of(new Info(gameId, color, ply, multiPv, depth, selDepth, score, nodes, nps, time, pv,
				pondering ? Boolean.TRUE : null));
	}
}
