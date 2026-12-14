package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.selfplay.FakeEnginesProperties;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import ch.fahsel.bestnode.client.settings.Settings;
import ch.fahsel.bestnode.protocol.Engines;
import ch.fahsel.bestnode.protocol.Hello;
import ch.fahsel.bestnode.protocol.Version;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Connect on a server without a token asks it for one (device authorization, RFC 8628, F05): the code is shown, the
 * client polls, slows down when told, stops when denied or cancelled, and with the token writes it to the settings
 * file and connects with it. A server without accounts takes the client by its name.
 */
@SpringBootTest(properties = "bestnode.uci.quit-timeout=3s")
@Import(RecordingExit.Config.class)
@DirtiesContext
class ConnectionsAuthorizationApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	private static final FakeServer SERVER = new FakeServer();

	private static final Path DIRECTORY = temporary();

	@Autowired
	private Connections connections;

	@Autowired
	private Settings settings;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake"), "bestnode.engines[0]");
		registry.add("bestnode.settings-file", () -> DIRECTORY.resolve("settings.yml").toString());
		registry.add("bestnode.servers[0].id", () -> "site");
		registry.add("bestnode.servers[0].name", () -> "box-3");
		registry.add("bestnode.servers[0].url", () -> SERVER.url().toString());
	}

	@AfterEach
	void offline() {
		connections.disconnect(false);
		await().atMost(WAIT).until(() -> !connections.state().active());
	}

	@AfterAll
	static void stopServer() {
		SERVER.close();
	}

	@Test
	void getsATokenOnceApprovedStoresItAndConnectsWithIt() throws IOException {
		SERVER.giveTokens("authorization_pending", "slow_down", "bn_" + "t".repeat(43));
		connections.connect("site");

		assertThat(SERVER.nextAuthorizationRequest(WAIT)).contains("\"name\":\"box-3\"").contains("bestnode-client");
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.AUTHORIZING);
		assertThat(connections.state().authorization().userCode()).isEqualTo("ABCD-EFGH");
		assertThat(connections.state().authorization().verificationUriComplete())
			.isEqualTo("http://site/connect?code=ABCD-EFGH");

		Hello hello = SERVER.next(Hello.class, WAIT);
		assertThat(hello.token()).isEqualTo("bn_" + "t".repeat(43));
		assertThat(settings.current().server("site").orElseThrow().token()).isEqualTo(hello.token());
		assertThat(Files.readString(DIRECTORY.resolve("settings.yml"))).contains(hello.token());
		List<Long> polls = SERVER.polls();
		assertThat(polls).hasSize(3);
		// after slow_down the interval of 1 s grows by 5 s
		assertThat(Duration.ofNanos(polls.get(2) - polls.get(1))).isGreaterThanOrEqualTo(Duration.ofMillis(5_900));

		SERVER.send(new Hello(Version.current(), "bestnode-server", "peter/box-3", null));
		SERVER.next(Engines.class, WAIT);
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.CONNECTED);
		assertThat(connections.state().account()).isEqualTo("peter/box-3");
	}

	@Test
	void signsInWithoutConnectingForTheSetupWizard() {
		SERVER.giveTokens("bn_" + "s".repeat(43));
		int connected = SERVER.connections();
		connections.signIn("site");

		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.OFFLINE
				&& "peter/box-3".equals(connections.state().account()));
		assertThat(connections.state().reason()).isNull();
		assertThat(settings.current().server("site").orElseThrow().token()).isEqualTo("bn_" + "s".repeat(43));
		assertThat(SERVER.connections()).isEqualTo(connected);
	}

	@Test
	void aDeniedCodeLeavesTheClientOfflineAndSaysSo() {
		SERVER.giveTokens("access_denied");
		connections.authorize("site");
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.OFFLINE);
		assertThat(connections.state().reason()).isEqualTo("the client was denied");
		assertThat(SERVER.polls()).hasSize(1);
	}

	@Test
	void anExpiredCodeLeavesTheClientOfflineAndSaysSo() {
		SERVER.giveTokens("expired_token");
		connections.authorize("site");
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.OFFLINE);
		assertThat(connections.state().reason()).isEqualTo("the code expired");
	}

	@Test
	void cancellingStopsPolling() {
		SERVER.giveTokens();
		connections.authorize("site");
		await().atMost(WAIT).until(() -> connections.state().phase() == ConnectionState.Phase.AUTHORIZING);
		await().atMost(WAIT).until(() -> SERVER.polls().size() >= 1);

		connections.disconnect(false);

		assertThat(connections.state().phase()).isEqualTo(ConnectionState.Phase.OFFLINE);
		assertThat(connections.state().reason()).isEqualTo("the authorization was cancelled");
		int polled = SERVER.polls().size();
		await().during(Duration.ofMillis(2_500)).atMost(WAIT).until(() -> SERVER.polls().size() == polled);
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-authorization");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
