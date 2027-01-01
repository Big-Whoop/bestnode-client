package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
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
 * A connection the network lost without telling either side: the socket stays open and nothing comes any more, not
 * even the server's pings. The client must not wait for it forever; it connects again and plays on.
 */
@SpringBootTest(properties = "bestnode.link.silence-timeout=3s")
@Import(RecordingExit.Config.class)
@DirtiesContext
class ServerLinkSilentServerApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final FakeServer SERVER = new FakeServer();

	@Autowired
	private Connections connections;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake"), "bestnode.engines[0]");
		registry.add("bestnode.servers[0].id", () -> "test");
		registry.add("bestnode.servers[0].name", () -> "box-2");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
		registry.add("bestnode.servers[0].connect-timeout", () -> "1s");
	}

	@AfterAll
	static void stopServer() {
		SERVER.close();
	}

	@Test
	void connectsAgainWhenTheServerIsSilentAndStaysWhileItPings() {
		connections.connect("test");
		signIn();
		// pings alone keep the connection, for longer than the timeout
		await().during(Duration.ofSeconds(5)).atMost(WAIT).until(() -> SERVER.connections() == 1);
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.CONNECTED);

		// the connection goes silent, and so do the next attempts: the server takes them but answers no upgrade
		SERVER.stalling(true);
		SERVER.silent(true);
		await().atMost(WAIT).until(() -> SERVER.stalls() >= 2);
		SERVER.stalling(false);

		SERVER.next(Hello.class, WAIT);
		assertThat(SERVER.connections()).isEqualTo(2);
		SERVER.silent(false);
		SERVER.send(new Hello(Version.current(), "bestnode-server", null, null));
		SERVER.next(Engines.class, WAIT);
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.CONNECTED);

		UUID game = UUID.randomUUID();
		SERVER.send(new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other"));
		SERVER.next(Ready.class, WAIT);
		SERVER.send(new Go(game, Color.WHITE, List.of(), 600_000, 600_000, 0, 0));
		assertThat(SERVER.next(BestMove.class, WAIT).gameId()).isEqualTo(game);
		connections.disconnect(false);
	}

	private static void signIn() {
		SERVER.next(Hello.class, WAIT);
		SERVER.send(new Hello(Version.current(), "bestnode-server", null, null));
		SERVER.next(Engines.class, WAIT);
	}
}
