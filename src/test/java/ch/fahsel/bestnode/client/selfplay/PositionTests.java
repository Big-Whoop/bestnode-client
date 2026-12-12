package ch.fahsel.bestnode.client.selfplay;

import static org.assertj.core.api.Assertions.assertThat;

import ch.fahsel.bestnode.client.engine.Fen;
import ch.fahsel.bestnode.client.engine.UciMove;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PositionTests {

	@Test
	void checkmateWinsForTheSideThatMated() {
		Position mated = position("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1", "a1a8");

		assertThat(mated.outcome()).contains(Outcome.win(Color.WHITE, Termination.NORMAL, "checkmate"));
		assertThat(position(Fen.START.value(), "f2f3", "e7e5", "g2g4", "d8h4").outcome())
			.contains(new Outcome("0-1", Termination.NORMAL, "checkmate"));
	}

	@Test
	void stalemateIsADraw() {
		assertThat(position("7k/8/5Q2/8/8/8/8/6K1 w - - 0 1", "f6g6").outcome())
			.contains(Outcome.draw("stalemate"));
	}

	@Test
	void threefoldRepetitionIsADraw() {
		Position twice = position(Fen.START.value(), "g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1");
		Position thrice = position(Fen.START.value(), "g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1", "f6g8");

		assertThat(twice.outcome()).isEmpty();
		assertThat(thrice.outcome()).contains(Outcome.draw("threefold repetition"));
	}

	@Test
	void fiftyMovesWithoutCaptureOrPawnMoveAreADraw() {
		assertThat(position("4k3/8/8/8/8/8/R7/4K3 w - - 98 80", "a2b2").outcome()).isEmpty();
		assertThat(position("4k3/8/8/8/8/8/R7/4K3 w - - 98 80", "a2b2", "e8d8").outcome())
			.contains(Outcome.draw("50-move rule"));
	}

	@Test
	void insufficientMaterialIsADraw() {
		assertThat(position("4k3/8/8/8/8/8/3r4/4K3 w - - 0 1", "e1d2").outcome())
			.contains(Outcome.draw("insufficient material"));
		assertThat(position("4k3/8/8/8/8/8/8/2B1K3 w - - 0 1").outcome()).contains(Outcome.draw("insufficient material"));
		assertThat(position("3bk3/8/8/8/8/8/8/2B1K3 w - - 0 1").outcome()).as("bishops on dark squares, d8 and c1")
			.contains(Outcome.draw("insufficient material"));
	}

	/** Mate is still possible with these, so FIDE plays on, unlike chesslib's own check. */
	@Test
	void minorPiecesThatCanStillMateAreNotADraw() {
		assertThat(position("1n2k3/8/8/8/8/8/8/1N2K3 w - - 0 1").outcome()).as("knight against knight").isEmpty();
		assertThat(position("1n2k3/8/8/8/8/8/8/2B1K3 w - - 0 1").outcome()).as("bishop against knight").isEmpty();
		assertThat(position("2b1k3/8/8/8/8/8/8/2B1K3 w - - 0 1").outcome()).as("bishops on c8 and c1, both colours").isEmpty();
	}

	@Test
	void knowsLegalMovesAndTheSideToMove() {
		Position start = position(Fen.START.value());

		assertThat(start.sideToMove()).isEqualTo(Color.WHITE);
		assertThat(start.isLegal(new UciMove("e2e4"))).isTrue();
		assertThat(start.isLegal(new UciMove("e2e5"))).isFalse();
		assertThat(start.isLegal(new UciMove("a1a1"))).isFalse();
		assertThat(position(Fen.START.value(), "e2e4").sideToMove()).isEqualTo(Color.BLACK);
		assertThat(position("4k3/P7/8/8/8/8/8/4K3 w - - 0 1").isLegal(new UciMove("a7a8q"))).isTrue();
		assertThat(position("4k3/8/8/8/8/8/8/R3K2R w KQ - 0 1").isLegal(new UciMove("e1g1"))).isTrue();
	}

	@Test
	void writesTheMovesAsSan() {
		assertThat(position(Fen.START.value(), "e2e4", "e7e5", "g1f3", "b8c6", "f1b5").san())
			.containsExactly("e4", "e5", "Nf3", "Nc6", "Bb5");
	}

	private static Position position(String fen, String... moves) {
		return Position.of(new Fen(fen), Stream.of(moves).map(UciMove::new).toList());
	}

	static List<UciMove> moves(String... moves) {
		return Stream.of(moves).map(UciMove::new).toList();
	}
}
