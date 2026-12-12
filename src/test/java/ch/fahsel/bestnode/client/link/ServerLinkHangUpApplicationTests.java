package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Info;
import ch.fahsel.bestnode.protocol.Notation;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.TimeControl;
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

/** A connection lost while an engine searches ends that engine with its children; the client reconnects without it (F06). */
@SpringBootTest(properties = "bestnode.uci.quit-timeout=3s")
@Import(RecordingExit.Config.class)
@DirtiesContext
class ServerLinkHangUpApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final FakeServer SERVER = new FakeServer();

	private static final Path PIDS = temporary().resolve("pids");

	@Autowired
	private RecordingExit exit;

	@Autowired
	private Connections connections;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake", "--pid-file", PIDS.toString(), "--child",
				FakeEngines.source().toString(), "--slow", "120000", "--infos", "1200"), "bestnode.engines[0]");
		// a list is bound from one property source: the whole server goes here
		registry.add("bestnode.servers[0].id", () -> "test");
		registry.add("bestnode.servers[0].name", () -> "box-2");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
	}

	/**
	 * The engine described at the start quit by itself, and the child it left behind is not part of a process
	 * tree any more (only a cancelled engine is ended with its children), so the test ends it.
	 */
	@AfterAll
	static void stopServerAndLeftovers() {
		SERVER.close();
		FakeEngines.pids(PIDS).forEach(pid -> ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly));
	}

	@Test
	void endsTheSearchingEngineWithItsChildrenAndReconnectsWithoutIt() {
		connections.connect("test");
		SERVER.next(Hello.class, WAIT);
		SERVER.send(new Hello(Version.current(), "bestnode-server", null, null));
		SERVER.next(Engines.class, WAIT);
		UUID game = UUID.randomUUID();
		SERVER.send(new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other"));
		SERVER.next(Ready.class, WAIT);
		SERVER.send(new Go(game, Color.WHITE, List.of(), 600_000, 600_000, 0, 0));
		SERVER.next(Info.class, WAIT);
		// describing the engine ran one process with its child before; the seat's process and child are last
		List<Long> pids = FakeEngines.pids(PIDS);
		assertThat(pids).hasSize(4);
		assertThat(pids.subList(2, 4)).allMatch(ServerLinkHangUpApplicationTests::alive);

		SERVER.hangUp();

		// F06: the client reconnects by itself, and keeps no engine of the lost connection.
		SERVER.next(Hello.class, WAIT);
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.RECONNECTING);
		assertThat(exit.code()).isEmpty();
		List<Long> seat = pids.subList(2, 4);
		await().atMost(WAIT)
			.untilAsserted(() -> assertThat(seat).as("alive").noneMatch(ServerLinkHangUpApplicationTests::alive));
		connections.disconnect(false);
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.OFFLINE);
	}

	private static boolean alive(long pid) {
		return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-hang-up");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
