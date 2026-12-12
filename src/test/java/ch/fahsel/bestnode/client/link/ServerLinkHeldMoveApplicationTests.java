package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.BestMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Notation;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.TimeControl;
import ch.fahsel.bestnode.protocol.Version;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A {@code bestmove} the engine makes while the connection is lost is kept and sent right after the seat's
 * {@code ready} on the next connection, once (F12).
 */
@SpringBootTest
@Import(RecordingExit.Config.class)
@DirtiesContext
class ServerLinkHeldMoveApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final long SEARCH_MS = 1_500;

	private static final FakeServer SERVER = new FakeServer();

	@Autowired
	private Connections connections;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake", "--slow", Long.toString(SEARCH_MS)),
				"bestnode.engines[0]");
		registry.add("bestnode.servers[0].id", () -> "test");
		registry.add("bestnode.servers[0].name", () -> "box-3");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
	}

	@AfterAll
	static void stopServer() {
		SERVER.close();
	}

	@Test
	void sendsTheMoveMadeWhileTheConnectionWasLostRightAfterTheSeatIsAssignedAgain() {
		connections.connect("test");
		signIn();
		UUID game = UUID.randomUUID();
		var assign = new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other");
		var go = new Go(game, Color.WHITE, List.of(), 600_000, 600_000, 0, 0);
		SERVER.send(assign);
		SERVER.next(Ready.class, WAIT);
		SERVER.send(go);
		SERVER.hangUp();

		// The client is back at once; the server answers only once the engine has made its move.
		SERVER.next(Hello.class, WAIT);
		await().pollDelay(Duration.ofMillis(SEARCH_MS * 2)).atMost(WAIT).until(() -> true);
		SERVER.send(new Hello(Version.current(), "bestnode-server", null, null));
		SERVER.next(Engines.class, WAIT);
		SERVER.send(assign);

		SERVER.next(Ready.class, WAIT);
		BestMove move = SERVER.next(BestMove.class, WAIT);
		assertThat(move.gameId()).isEqualTo(game);
		assertThat(move.engineTimeMs()).isGreaterThanOrEqualTo(SEARCH_MS - 100);

		// the server asks again for the position: the same move is not sent twice
		SERVER.send(go);
		assertThatThrownBy(() -> SERVER.next(BestMove.class, Duration.ofSeconds(2))).isInstanceOf(AssertionError.class);
		connections.disconnect(false);
	}

	private static void signIn() {
		SERVER.next(Hello.class, WAIT);
		SERVER.send(new Hello(Version.current(), "bestnode-server", null, null));
		SERVER.next(Engines.class, WAIT);
	}
}
