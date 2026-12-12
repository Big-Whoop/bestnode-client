package ch.fahsel.bestnode.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import ch.fahsel.bestnode.client.process.ProcessRunner;
import ch.fahsel.bestnode.client.selfplay.SelfPlay;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The client as it starts by default: self-play is off, so a configured engine does not start. */
@SpringBootTest
class BestNodeClientApplicationTests {

	private static final Path PIDS = temporary().resolve("pids");

	@Autowired
	private ProcessRunner processRunner;

	@Autowired
	private SelfPlay selfPlay;

	@DynamicPropertySource
	static void engine(DynamicPropertyRegistry registry) {
		var engine = FakeEngines.engine("fake", "--pid-file", PIDS.toString());
		registry.add("bestnode.engines[0].name", engine::name);
		registry.add("bestnode.engines[0].command", engine::command);
		List<String> arguments = engine.arguments();
		for (int i = 0; i < arguments.size(); i++) {
			String argument = arguments.get(i);
			registry.add("bestnode.engines[0].arguments[" + i + "]", () -> argument);
		}
	}

	@Test
	void startsWithItsProcessRunnerAndNoEngine() {
		assertThat(processRunner).isNotNull();
		assertThat(selfPlay.isRunning()).isTrue();
		await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).until(() -> !Files.exists(PIDS));
	}

	private static Path temporary() {
		try {
			return Files.createTempDirectory("bestnode-client");
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
