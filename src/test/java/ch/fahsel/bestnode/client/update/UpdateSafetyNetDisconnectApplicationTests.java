package ch.fahsel.bestnode.client.update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.link.ConnectionState;
import ch.fahsel.bestnode.client.link.Connections;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * A version started after an update whose user disconnects it while it still connects again is not undone: that is
 * no fault of the version; without another connect within the start timeout it counts as started.
 */
@SpringBootTest
@DirtiesContext
class UpdateSafetyNetDisconnectApplicationTests {

	private static final Path APP = app();

	private static final FakeLauncher LAUNCHER = new FakeLauncher(APP, "9.9.0");

	/** A server that never answers the handshake, so that the client stays connecting. */
	private static final DisposableServer SILENT = HttpServer.create()
		.host("127.0.0.1")
		.port(0)
		.handle((request, response) -> request.method().name().equals("HEAD") ? response.status(404).send()
				: Mono.never())
		.bindNow();

	@Autowired
	private Connections connections;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		registry.add("bestnode.servers[0].id", () -> "lab");
		registry.add("bestnode.servers[0].url", () -> "ws://127.0.0.1:" + SILENT.port() + "/ws/client");
		registry.add("bestnode.servers[0].name", () -> "box");
		registry.add("bestnode.servers[0].connect-timeout", () -> "1s");
		registry.add("bestnode.update.start-timeout", () -> "8s");
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		LauncherBridge testLauncher() {
			return LAUNCHER;
		}
	}

	@AfterAll
	static void stopServer() {
		SILENT.disposeNow();
	}

	@Test
	void keepsAVersionTheUserDisconnectsWhileItConnectsAgain() {
		await().atMost(Duration.ofSeconds(15))
			.until(() -> connections.state().phase() == ConnectionState.Phase.CONNECTING
					&& "lab".equals(connections.state().server()));
		connections.disconnect(false);
		Path version = APP.resolve("9.9.0");
		// decided only when the start timeout ends without another connect
		await().atMost(Duration.ofSeconds(30)).until(() -> Files.exists(version.resolve("started")));
		assertThat(version.resolve("broken")).doesNotExist();
		assertThat(LAUNCHER.switches).isEmpty();
	}

	/** The app folder as the launcher left it: the new version's folder, and the server the version before used. */
	private static Path app() {
		try {
			Path app = Files.createTempDirectory("bestnode-app");
			Files.createDirectories(app.resolve("9.9.0"));
			Files.writeString(app.resolve("9.9.0").resolve("tried"), "");
			Files.writeString(app.resolve(Updates.RECONNECT), "lab");
			return app;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
