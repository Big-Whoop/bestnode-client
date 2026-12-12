package ch.fahsel.bestnode.client.selfplay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.engine.FakeEngines;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** An engine that rejects its options: the game cannot be played, the client exits with 1. */
@SpringBootTest(properties = { "bestnode.selfplay.enabled=true", "bestnode.selfplay.white=fake",
		"bestnode.selfplay.black=fake" })
@Import(RecordingExit.Config.class)
@DirtiesContext
class SelfPlayFailureApplicationTests {

	@Autowired
	private RecordingExit exit;

	@DynamicPropertySource
	static void engine(DynamicPropertyRegistry registry) {
		FakeEnginesProperties.register(registry, FakeEngines.engine("fake", Map.of("Style", "Wild")), "bestnode.engines[0]");
	}

	@Test
	void exitsWithOne() {
		await().atMost(Duration.ofMinutes(1)).until(() -> exit.code().isPresent());

		assertThat(exit.code()).contains(1);
	}
}
