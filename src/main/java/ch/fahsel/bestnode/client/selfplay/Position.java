package ch.fahsel.bestnode.client.selfplay;

import ch.fahsel.bestnode.client.engine.Fen;
import ch.fahsel.bestnode.client.engine.UciMove;
import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.PieceType;
import com.github.bhlangonijr.chesslib.Square;
import com.github.bhlangonijr.chesslib.Side;
import com.github.bhlangonijr.chesslib.move.Move;
import com.github.bhlangonijr.chesslib.move.MoveConversionException;
import com.github.bhlangonijr.chesslib.move.MoveList;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A position as the start position and the moves played from it, with the rules of chess from chesslib. The
 * board is rebuilt from the moves, so a {@code Position} holds no state that changes. The moves are legal
 * ones: each was checked with {@link #isLegal} in the position before it.
 */
final class Position {

	private final Fen start;

	private final List<UciMove> moves;

	private final Board board = new Board();

	private final MoveList played;

	private Position(Fen start, List<UciMove> moves) {
		this.start = start;
		this.moves = List.copyOf(moves);
		this.board.loadFromFen(start.value());
		this.played = new MoveList(start.value());
		for (UciMove move : this.moves) {
			Move chessMove = new Move(move.value(), board.getSideToMove());
			board.doMove(chessMove);
			played.add(chessMove);
		}
	}

	static Position of(Fen start, List<UciMove> moves) {
		return new Position(start, moves);
	}

	Color sideToMove() {
		return board.getSideToMove() == Side.WHITE ? Color.WHITE : Color.BLACK;
	}

	boolean isLegal(UciMove move) {
		return board.legalMoves().contains(new Move(move.value(), board.getSideToMove()));
	}

	/** The end of the game in this position by the rules, if it has ended: mate, stalemate or a draw. */
	Optional<Outcome> outcome() {
		if (board.isMated()) {
			return Optional.of(Outcome.win(sideToMove().opponent(), Termination.NORMAL, "checkmate"));
		}
		if (board.isStaleMate()) {
			return Optional.of(Outcome.draw("stalemate"));
		}
		if (board.isRepetition(3)) {
			return Optional.of(Outcome.draw("threefold repetition"));
		}
		if (board.getHalfMoveCounter() >= 100) {
			return Optional.of(Outcome.draw("50-move rule"));
		}
		if (insufficientMaterial()) {
			return Optional.of(Outcome.draw("insufficient material"));
		}
		return Optional.empty();
	}

	/**
	 * Whether neither side can mate by any series of legal moves, as FIDE counts it: no pawns, rooks or queens,
	 * and at most one knight or bishop on the board, or only bishops, all on squares of one colour. chesslib's own
	 * check also counts knight against knight as a draw, where a mate is possible.
	 */
	private boolean insufficientMaterial() {
		List<Square> minors = new ArrayList<>();
		for (Square square : Square.values()) {
			if (square == Square.NONE) {
				continue;
			}
			PieceType type = board.getPiece(square).getPieceType();
			if (type == PieceType.PAWN || type == PieceType.ROOK || type == PieceType.QUEEN) {
				return false;
			}
			if (type == PieceType.KNIGHT || type == PieceType.BISHOP) {
				minors.add(square);
			}
		}
		if (minors.size() <= 1) {
			return true;
		}
		boolean onlyBishops = minors.stream().allMatch(square -> board.getPiece(square).getPieceType() == PieceType.BISHOP);
		return onlyBishops && minors.stream().map(Square::isLightSquare).distinct().count() == 1;
	}

	/** The moves in Standard Algebraic Notation. */
	List<String> san() {
		try {
			return List.of(played.toSanArray());
		}
		catch (MoveConversionException ex) {
			throw new IllegalStateException("chesslib cannot write the moves of " + start + " " + moves + " as SAN", ex);
		}
	}
}
