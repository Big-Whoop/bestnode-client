package ch.fahsel.bestnode.client.selfplay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The client in self-play mode: it plays the game when it starts, writes the PGN and exits with 0. */
@SpringBootTest(properties = { "bestnode.selfplay.enabled=true", "bestnode.selfplay.white=fake",
		"bestnode.selfplay.black=fake", "bestnode.selfplay.time=30s", "bestnode.selfplay.increment=0s",
		"bestnode.uci.quit-timeout=3s" })
@Import(RecordingExit.Config.class)
@DirtiesContext
class SelfPlayApplicationTests {

	private static final Path GAMES = temporary();

	@Autowired
	private RecordingExit exit;

	@DynamicPropertySource
	static void engine(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake"), "bestnode.engines[0]");
		registry.add("bestnode.selfplay.pgn-directory", GAMES::toString);
	}

	@Test
	void playsTheGameWritesItAndExitsWithZero() throws IOException {
		await().atMost(Duration.ofMinutes(2)).until(() -> exit.code().isPresent());

		assertThat(exit.code()).contains(0);
		try (Stream<Path> files = Files.list(GAMES)) {
			List<Path> games = files.toList();
			assertThat(games).singleElement().satisfies(file -> {
				assertThat(file.getFileName().toString()).endsWith("-fake-vs-fake.pgn");
				assertThat(Files.readString(file)).contains("[Event \"BestNode self-play\"]", "[TimeControl \"30+0\"]",
						"[WhiteEngine \"FakeEngine ");
			});
		}
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-games");
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
