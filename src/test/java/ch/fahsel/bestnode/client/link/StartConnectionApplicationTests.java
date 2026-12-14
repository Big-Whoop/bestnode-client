package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** With {@code bestnode.connect-at-start} the client connects by itself after start (F25). */
@SpringBootTest
@DirtiesContext
class StartConnectionApplicationTests {

	@Autowired
	private Connections connections;

	@DynamicPropertySource
	static void server(DynamicPropertyRegistry registry) {
		registry.add("bestnode.servers[0].id", () -> "lab");
		// nothing listens on the discard port: the attempt fails as after Connect
		registry.add("bestnode.servers[0].url", () -> "ws://127.0.0.1:9/ws/client");
		registry.add("bestnode.servers[0].name", () -> "box");
		registry.add("bestnode.servers[0].connect-timeout", () -> "1s");
		registry.add("bestnode.connect-at-start", () -> "lab");
	}

	@Test
	void connectsToTheServerAfterStartAndShowsWhyItFailed() {
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
			ConnectionState state = connections.state();
			assertThat(state.server()).isEqualTo("lab");
			assertThat(state.reason()).contains("Connection refused");
		});
	}
}
