package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.EngineProperties;
import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.client.settings.SettingsConflictException;
import ch.fahsel.bestnode.client.ui.UiServer;
import ch.fahsel.bestnode.protocol.Assign;
import ch.fahsel.bestnode.protocol.Color;
import ch.fahsel.bestnode.protocol.End;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Go;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Info;
import ch.fahsel.bestnode.protocol.Notation;
import ch.fahsel.bestnode.protocol.ProtocolVersion;
import ch.fahsel.bestnode.protocol.Ready;
import ch.fahsel.bestnode.protocol.Result;
import ch.fahsel.bestnode.protocol.Termination;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * Connecting by hand (F10): one server at a time, disconnecting now or after the running games, a refusal, a
 * disabled engine left out, and {@code bestnode.server} of F02 taken over as a server without connecting.
 * Reconnecting after a signed-in connection is lost (F06).
 */
@SpringBootTest(properties = { "bestnode.uci.quit-timeout=3s", "bestnode.server.name=legacy" })
@Import(RecordingExit.Config.class)
@DirtiesContext
class ConnectionsApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final FakeServer SERVER = new FakeServer();

	/** A server that goes away for good. */
	private static final FakeServer GONE = new FakeServer();

	private static final Path PIDS = temporary().resolve("pids");

	/** A site that moved for good to {@link #SERVER}, as www.bestnode.org to play.bestnode.org. */
	private static final DisposableServer MOVED = HttpServer.create()
		.host("127.0.0.1")
		.port(0)
		.handle((request, response) -> response.status(301)
			.header("Location", "http://127.0.0.1:" + SERVER.url().getPort() + "/")
			.send())
		.bindNow();

	@Autowired
	private Connections connections;

	@Autowired
	private Settings settings;

	@Autowired
	private RecordingExit exit;

	@Autowired
	private UiServer ui;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake", "--pid-file", PIDS.toString(), "--slow",
				"120000", "--infos", "1200"), "bestnode.engines[0]");
		FakeEnginesProperties.register(registry, FakeEngines.engine("off"), "bestnode.engines[1]");
		registry.add("bestnode.engines[1].enabled", () -> "false");
		// a seat left without its assign after a reconnect ends well within WAIT
		registry.add("bestnode.reassign-timeout", () -> "5s");
		registry.add("bestnode.servers[0].id", () -> "one");
		registry.add("bestnode.servers[0].name", () -> "box-3");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
		registry.add("bestnode.servers[1].id", () -> "two");
		registry.add("bestnode.servers[1].name", () -> "box-3");
		registry.add("bestnode.servers[1].url", () -> SERVER.url().toString());
		registry.add("bestnode.servers[2].id", () -> "gone");
		registry.add("bestnode.servers[2].name", () -> "box-3");
		registry.add("bestnode.servers[2].url", () -> GONE.url().toString());
		registry.add("bestnode.servers[3].id", () -> "moved");
		registry.add("bestnode.servers[3].name", () -> "box-3");
		registry.add("bestnode.servers[3].url", () -> "ws://127.0.0.1:" + MOVED.port() + "/ws/client");
		registry.add("bestnode.server.url", () -> "ws://legacy.example:8080/ws/client");
	}

	@AfterEach
	void offline() {
		connections.disconnect(false);
		await().atMost(WAIT).until(() -> !connections.state().active());
	}

	@AfterAll
	static void stopServer() {
		SERVER.close();
		GONE.close();
		MOVED.disposeNow();
		FakeEngines.pids(PIDS).forEach(pid -> ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly));
	}

	@Test
	void takesOverTheServerOfF02WithoutConnecting() {
		await().atMost(WAIT).until(() -> settings.current().server("default").isPresent());
		assertThat(settings.current().server("default").orElseThrow().url().toString())
			.isEqualTo("ws://legacy.example:8080/ws/client");
		assertThat(settings.current().server("default").orElseThrow().name()).isEqualTo("legacy");
		assertThat(connections.state().server()).isNotEqualTo("default");
	}

	@Test
	void connectsToOneServerAtATimeWithoutTheDisabledEngine() {
		connections.connect("one");
		assertThatThrownBy(() -> connections.connect("two")).isInstanceOf(SettingsConflictException.class);
		signIn();
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.CONNECTED);
		assertThat(connections.state().software()).isEqualTo("bestnode-server");
	}

	@Test
	void connectsWhereASiteMovedForGoodAndKeepsTheNewAddress() {
		connections.connect("moved");
		signIn();
		assertThat(connections.state().server()).isEqualTo("moved");
		assertThat(settings.current().server("moved").orElseThrow().url()).isEqualTo(SERVER.url());
	}

	@Test
	void disconnectingNowEndsTheEngineOfARunningGame() {
		connections.connect("one");
		signIn();
		UUID game = UUID.randomUUID();
		SERVER.send(new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other"));
		SERVER.next(Ready.class, WAIT);
		SERVER.send(new Go(game, Color.WHITE, List.of(), 600_000, 600_000, 0, 0));
		SERVER.next(Info.class, WAIT);
		List<Long> pids = FakeEngines.pids(PIDS);
		long seat = pids.getLast();
		assertThat(alive(seat)).isTrue();

		connections.disconnect(false);

		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.OFFLINE);
		await().atMost(WAIT).until(() -> !alive(seat));
		assertThat(exit.code()).isEmpty();
	}

	@Test
	void disconnectingAfterTheGamesRefusesNewOnesAndLeavesWhenTheLastEnds() {
		connections.connect("one");
		signIn();
		UUID game = UUID.randomUUID();
		SERVER.send(new Assign(game, Color.BLACK, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other"));
		SERVER.next(Ready.class, WAIT);

		connections.disconnect(true);
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.DISCONNECTING);
		UUID next = UUID.randomUUID();
		SERVER.send(new Assign(next, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other"));
		End refused = SERVER.next(End.class, WAIT);
		assertThat(refused.gameId()).isEqualTo(next);
		assertThat(refused.reason()).isEqualTo("the client is disconnecting");
		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.DISCONNECTING);

		SERVER.send(new End(game, Color.BLACK, Result.DRAW, Termination.NORMAL, "agreed"));
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.OFFLINE);
		assertThat(connections.state().reason()).isEqualTo("disconnected after the running games");
	}

	@Test
	void aGameWhoseEngineIsRemovedPlaysToItsEnd() {
		connections.connect("one");
		signIn();
		UUID game = UUID.randomUUID();
		SERVER.send(new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other"));
		SERVER.next(Ready.class, WAIT);
		long seat = FakeEngines.pids(PIDS).getLast();
		EngineProperties.Engine fake = settings.current().engine("fake").orElseThrow();
		try {
			settings.update(current -> current.withoutEngine("fake")).block();
			assertThat(settings.current().engine("fake")).isEmpty();

			SERVER.send(new Go(game, Color.WHITE, List.of(), 600_000, 600_000, 0, 0));
			SERVER.next(Info.class, WAIT);
			assertThat(alive(seat)).isTrue();
			SERVER.send(new End(game, Color.WHITE, Result.DRAW, Termination.NORMAL, "agreed"));
			await().atMost(WAIT).until(() -> !alive(seat));
			assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.CONNECTED);
		}
		finally {
			settings.update(current -> current.withEngine(fake)).block();
		}
	}

	@Test
	void theEnginesAndThePlayTabAreLockedWhileConnectedToAServerBeforeProtocol017AndTheServersAreNot() {
		WebTestClient client = WebTestClient.bindToServer().baseUrl("http://localhost:" + ui.port())
			.responseTimeout(WAIT).build();
		connections.connect("one");
		// a server of protocol 0.17 takes changed limits while connected (F44, LimitsWhileConnectedApplicationTests)
		signIn(new Version(ProtocolVersion.MAJOR, 16));
		String origin = "http://localhost:" + ui.port();
		client.put().uri("/api/play").header(HttpHeaders.ORIGIN, origin).contentType(MediaType.APPLICATION_JSON)
			.bodyValue("{\"limits\": {\"threads\": 1}}").exchange().expectStatus().isEqualTo(HttpStatus.CONFLICT)
			.expectBody().jsonPath("$.error").value(error -> assertThat((String) error).contains("Disconnect first"));
		client.post().uri("/api/engines/fake/enabled").header(HttpHeaders.ORIGIN, origin)
			.contentType(MediaType.APPLICATION_JSON).bodyValue("{\"enabled\": false}").exchange().expectStatus()
			.isEqualTo(HttpStatus.CONFLICT);
		client.get().uri("/api/settings").exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.locked").isEqualTo(true);
		// servers stay editable, and disconnecting works
		client.put().uri("/api/servers/gone").header(HttpHeaders.ORIGIN, origin).contentType(MediaType.APPLICATION_JSON)
			.bodyValue("{\"id\": \"gone\", \"url\": \"" + GONE.url() + "\", \"name\": \"box-4\", \"connectTimeout\": \"5s\"}").exchange().expectStatus().isOk();
		client.post().uri("/api/disconnect").header(HttpHeaders.ORIGIN, origin).contentType(MediaType.APPLICATION_JSON)
			.bodyValue("{\"when\": \"now\"}").exchange().expectStatus().is2xxSuccessful();
		await().atMost(WAIT).until(() -> !connections.state().active());
		client.get().uri("/api/settings").exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.locked").isEqualTo(false);
		assertThat(settings.current().engine("fake").orElseThrow().enabled()).isTrue();
	}

	@Test
	void aRefusalIsShownAndTheClientStaysOffline() {
		connections.connect("two");
		SERVER.next(Hello.class, WAIT);
		SERVER.refuse(4001, "unknown token");
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.REFUSED);
		assertThat(connections.state().code()).isEqualTo(4001);
		assertThat(connections.state().reason()).isEqualTo("unknown token");
		assertThat(exit.code()).isEmpty();
	}

	@Test
	void reconnectsAfterARestartOfTheServerWithoutKeepingTheEngine() {
		connections.connect("one");
		signIn();
		UUID game = UUID.randomUUID();
		SERVER.send(new Assign(game, Color.WHITE, "fake", Notation.START_FEN, new TimeControl(600_000, 0), "other"));
		SERVER.next(Ready.class, WAIT);
		long seat = FakeEngines.pids(PIDS).getLast();
		int before = SERVER.connections();

		SERVER.refuse(1012, "service restart");

		signIn();
		assertThat(SERVER.connections()).isEqualTo(before + 1);
		await().atMost(WAIT).until(() -> !alive(seat));
		assertThat(connections.state().attempt()).isNull();
		assertThat(exit.code()).isEmpty();
	}

	@Test
	void aRefusalOrAReplacementAfterTheSignInEndsReconnecting() {
		connections.connect("one");
		signIn();
		int before = SERVER.connections();

		SERVER.refuse(4005, "replaced");

		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.REFUSED);
		assertThat(connections.state().code()).isEqualTo(4005);
		assertThat(SERVER.connections()).isEqualTo(before);
	}

	@Test
	void keepsTryingAServerThatIsGoneUntilTheUserDisconnects() {
		connections.connect("gone");
		GONE.next(Hello.class, WAIT);
		GONE.send(new Hello(Version.current(), "bestnode-server", null, null));
		GONE.next(Engines.class, WAIT);
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.CONNECTED);

		GONE.close();
		GONE.hangUp();

		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.RECONNECTING
				&& connections.state().attempt() != null && connections.state().attempt() >= 3);
		assertThat(connections.state().reason()).isNotBlank();
		assertThat(connections.state().active()).isTrue();

		connections.disconnect(true);

		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.OFFLINE);
	}

	private void signIn() {
		signIn(Version.current());
	}

	private void signIn(Version version) {
		SERVER.next(Hello.class, WAIT);
		SERVER.send(new Hello(version, "bestnode-server", null, null));
		Engines engines = SERVER.next(Engines.class, WAIT);
		assertThat(engines.engines()).extracting(engine -> engine.name()).containsExactly("fake");
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.CONNECTED);
	}

	private static boolean alive(long pid) {
		return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-connections");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
