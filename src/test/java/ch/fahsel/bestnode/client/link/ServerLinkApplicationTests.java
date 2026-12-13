package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.AutoJoinProperties;
import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.AutoJoin;
import ch.fahsel.bestnode.protocol.BestMove;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.EngineDescription;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Notation;
import ch.fahsel.bestnode.protocol.Ping;
import ch.fahsel.bestnode.protocol.Pong;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.Result;
import ch.fahsel.bestnode.protocol.Termination;
import ch.fahsel.bestnode.protocol.TimeControl;
import ch.fahsel.bestnode.protocol.Variant;
import ch.fahsel.bestnode.protocol.Version;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * The client against a server the test plays: offline until it is told to connect, then hello, the engine's
 * description, pongs, one seat played, and the connection lost, without an exit, when the server hangs up.
 */
@SpringBootTest(properties = "bestnode.uci.quit-timeout=3s")
@Import(RecordingExit.Config.class)
@DirtiesContext
class ServerLinkApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final FakeServer SERVER = new FakeServer();

	private static final Path LOG = temporary().resolve("received");

	@Autowired
	private RecordingExit exit;

	@Autowired
	private Connections connections;

	@Autowired
	private Settings settings;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake", "--log", LOG.toString()),
				"bestnode.engines[0]");
		FakeEnginesProperties.register(registry, FakeEngines.engine("second"), "bestnode.engines[1]");
		FakeEnginesProperties.register(registry, FakeEngines.engine("unannounced"), "bestnode.engines[2]");
		registry.add("bestnode.limits.announced", () -> "2");
		// a list is bound from one property source: the whole server goes here
		registry.add("bestnode.servers[0].id", () -> "test");
		registry.add("bestnode.servers[0].name", () -> "box-1");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
	}

	@AfterAll
	static void stopServer() {
		SERVER.close();
	}

	@Test
	void signsInDescribesItsEnginesAndPlaysWhatItIsAssigned() {
		await().during(Duration.ofSeconds(1)).atMost(WAIT).until(() -> SERVER.connections() == 0);
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.OFFLINE);
		connections.connect("test");
		Hello hello = SERVER.next(Hello.class, WAIT);
		assertThat(hello.name()).isEqualTo("box-1");
		assertThat(hello.token()).isNull();
		assertThat(hello.protocol()).isEqualTo(Version.current());

		SERVER.send(new Hello(Version.current(), "bestnode-server", null, null));
		Engines engines = SERVER.next(Engines.class, WAIT);
		assertThat(engines.engines()).extracting(EngineDescription::name).containsExactly("fake", "second");
		assertThat(engines.engines().getFirst().idName()).startsWith("FakeEngine ");
		assertThat(engines.limits().loaded()).isEqualTo(2);
		assertThat(engines.limits().busy()).isEqualTo(1);
		// the machine's cores (F20): physical where /proc/cpuinfo has them, else the logical CPUs
		assertThat(engines.limits().cores()).isPositive();
		assertThat(engines.engines().getFirst().threads()).as("the fake engine's default Threads").isEqualTo(1);
		assertThat(engines.engines()).allSatisfy(engine -> assertThat(engine.autoJoin()).isNull());

		// F21: changed auto-join criteria reach the server at once, without a reconnect
		settings.update(current -> current.withEngine("second", engine -> engine.withAutoJoin(new AutoJoinProperties(true,
				List.of("standard"), 60, 604, null, null, List.of(), null, null, List.of())))).block();
		Engines changed = SERVER.next(Engines.class, WAIT);
		assertThat(changed.engines()).extracting(EngineDescription::name).containsExactly("fake", "second");
		assertThat(changed.engines().get(1).autoJoin())
			.isEqualTo(new AutoJoin(List.of(Variant.STANDARD), 60, 604, null, null, null, null, null, null));
		assertThat(changed.engines().getFirst().autoJoin()).isNull();

		SERVER.send(new Ping(42));
		assertThat(SERVER.next(Pong.class, WAIT).nonce()).isEqualTo(42);

		UUID game = UUID.randomUUID();
		SERVER.send(new Assign(game, Color.BLACK, "fake", Notation.START_FEN, new TimeControl(60_000, 0), "other"));
		assertThat(SERVER.next(Ready.class, WAIT)).isEqualTo(new Ready(game, Color.BLACK));
		SERVER.send(new Go(game, Color.BLACK, List.of("e2e4"), 59_000, 60_000, 0, 0));
		BestMove move = SERVER.next(BestMove.class, WAIT);
		assertThat(move.gameId()).isEqualTo(game);
		assertThat(Notation.isUciMove(move.move())).isTrue();
		SERVER.send(new End(game, Color.BLACK, Result.WHITE_WINS, Termination.ABANDONED, "white left"));
		await().atMost(WAIT).until(() -> FakeEngines.received(LOG).contains("quit"));
		assertThat(exit.code()).isEmpty();

		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.CONNECTED);

		// A signed-in connection that is lost is reconnected by itself (F06).
		SERVER.hangUp();
		SERVER.next(Hello.class, WAIT);
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.RECONNECTING);
		assertThat(exit.code()).isEmpty();
		connections.disconnect(false);
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.OFFLINE);
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-link");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
