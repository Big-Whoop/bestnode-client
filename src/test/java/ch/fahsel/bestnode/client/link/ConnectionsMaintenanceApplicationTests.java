package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Maintenance;
import ch.fahsel.bestnode.protocol.Version;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A server's scheduled update (F27): the client keeps what it was told, also in a file next to its settings, and
 * connects to that server neither to reconnect nor by hand between T and {@code reconnectAt}; then it tries again,
 * even before it was ever signed in, until the server is back.
 */
@SpringBootTest(properties = "bestnode.uci.quit-timeout=3s")
@Import(RecordingExit.Config.class)
@DirtiesContext
class ConnectionsMaintenanceApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final Duration HOLD = Duration.ofSeconds(4);

	private static final FakeServer SERVER = new FakeServer();

	@Autowired
	private Connections connections;

	@Autowired
	private Settings settings;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake"), "bestnode.engines[0]");
		registry.add("bestnode.servers[0].id", () -> "play");
		registry.add("bestnode.servers[0].name", () -> "box-9");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
	}

	@AfterAll
	static void stopServer() {
		SERVER.close();
	}

	@Test
	void waitsForTheServersUpdateBeforeConnectingAgainAndForgetsItOnceTheServerIsBackOrCancelsIt() throws Exception {
		connections.connect("play");
		signIn();
		Instant at = Instant.now().minusSeconds(1);
		Instant reconnectAt = Instant.now().plus(HOLD);
		SERVER.send(new Maintenance(Maintenance.Phase.UPDATE, at, "0.10.0", reconnectAt));
		await().atMost(WAIT).until(() -> connections.notice().isPresent());
		Path stored = settings.file().resolveSibling(Connections.NOTICE_FILE);
		await().atMost(WAIT).until(() -> Files.exists(stored));
		assertThat(Files.readString(stored)).contains("UPDATE", "0.10.0", reconnectAt.toString());

		int before = SERVER.connections();
		SERVER.refuse(1001, "the server updates");

		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.RECONNECTING
				&& "the server updates".equals(connections.state().reason()));
		assertThat(connections.state().nextAttempt()).isAfterOrEqualTo(reconnectAt);
		Thread.sleep(HOLD.toMillis() / 2);
		assertThat(SERVER.connections()).as("no attempt before reconnectAt").isEqualTo(before);

		signIn();
		assertThat(Instant.now()).isAfterOrEqualTo(reconnectAt);
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.CONNECTED);
		// the server back after its update says nothing: the update is over, and so is the notice
		await().atMost(WAIT).until(() -> connections.notice().isEmpty() && !Files.exists(stored));

		// a connect by hand inside the window waits too
		Instant again = Instant.now().plus(HOLD);
		SERVER.send(new Maintenance(Maintenance.Phase.UPDATE, Instant.now().minusSeconds(1), null, again));
		await().atMost(WAIT).until(() -> connections.notice().map(MaintenanceNotice::reconnectAt).filter(again::equals).isPresent());
		connections.disconnect(false);
		int disconnected = SERVER.connections();
		connections.connect("play");
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.RECONNECTING);
		Thread.sleep(HOLD.toMillis() / 2);
		assertThat(SERVER.connections()).isEqualTo(disconnected);
		signIn();

		SERVER.send(new Maintenance(Maintenance.Phase.CANCELLED, null, null, null));
		await().atMost(WAIT).until(() -> connections.notice().isEmpty() && !Files.exists(stored));
		connections.disconnect(false);
	}

	private static void signIn() {
		SERVER.next(Hello.class, WAIT);
		SERVER.send(new Hello(Version.current(), "bestnode-server", null, null));
		SERVER.next(Engines.class, WAIT);
	}
}
