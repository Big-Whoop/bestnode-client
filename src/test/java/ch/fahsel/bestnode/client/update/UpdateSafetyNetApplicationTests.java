package ch.fahsel.bestnode.client.update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A version started after an update that cannot sign in again within the start timeout marks itself broken, keeps
 * the server for the version before, and asks the launcher to switch back (F25, server ADR 0041).
 */
@SpringBootTest
@DirtiesContext
class UpdateSafetyNetApplicationTests {

	private static final Path APP = app();

	private static final FakeLauncher LAUNCHER = new FakeLauncher(APP, "9.9.0");

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		registry.add("bestnode.servers[0].id", () -> "lab");
		// nothing listens on the discard port
		registry.add("bestnode.servers[0].url", () -> "ws://127.0.0.1:9/ws/client");
		registry.add("bestnode.servers[0].name", () -> "box");
		registry.add("bestnode.servers[0].connect-timeout", () -> "1s");
		registry.add("bestnode.update.start-timeout", () -> "5s");
	}

	@TestConfiguration
	static class Config {

		@Bean
		@Primary
		LauncherBridge testLauncher() {
			return LAUNCHER;
		}
	}

	@Test
	void undoesAVersionThatDoesNotSignInAgain() throws IOException {
		await().atMost(Duration.ofSeconds(30)).until(() -> LAUNCHER.switches.size() == 1);
		Path version = APP.resolve("9.9.0");
		assertThat(version.resolve("started")).doesNotExist();
		assertThat(Files.readString(version.resolve("broken"))).contains("lab");
		assertThat(Files.readString(APP.resolve(Updates.RECONNECT))).isEqualTo("lab");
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
