package ch.fahsel.bestnode.client.play;

import ch.fahsel.bestnode.client.engine.UciMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Info;
import ch.fahsel.bestnode.protocol.Score;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads an engine's {@code info} line into typed fields. Only the fields the protocol carries are read; a
 * line with none of them, an {@code info string}, or a line that cannot be read gives nothing. The
 * principal variation stops at the first token that is not a move in UCI notation, at most 256 moves.
 */
final class InfoParser {

	static final int MAX_PV = 256;

	private InfoParser() {
	}

	static Optional<Info> parse(String line, UUID gameId, Color color, int ply) {
		String[] tokens = line.strip().split("\\s+");
		if (tokens.length < 2 || !tokens[0].equals("info") || tokens[1].equals("string")) {
			return Optional.empty();
		}
		Integer multiPv = null;
		Integer depth = null;
		Integer selDepth = null;
		Integer cp = null;
		Integer mate = null;
		Score.Bound bound = null;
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
			return Optional.empty();
		}
		if (depth == null && cp == null && mate == null && pv.isEmpty() && nodes == null) {
			return Optional.empty();
		}
		Score score = cp == null && mate == null ? null : new Score(cp, mate, bound);
		return Optional.of(new Info(gameId, color, ply, multiPv, depth, selDepth, score, nodes, nps, time, pv));
	}
}
