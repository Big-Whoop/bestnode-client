package ch.fahsel.bestnode.client.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.fahsel.bestnode.client.BestNodeClientApplication;
import ch.fahsel.bestnode.client.selfplay.RecordingExit;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * How the web UI starts: a second client with the same settings hands over to the first and exits with 0; a port
 * that another program uses stops the client; bound beyond loopback it answers to the machine's addresses and the
 * allowed names, and limits wrong keys.
 */
class UiStartApplicationTests {

	private static final Duration WAIT = Duration.ofSeconds(30);

	@TempDir
	Path folder;

	@Test
	void aSecondStartWithTheSameSettingsHandsOverToTheFirst() {
		String settings = "--bestnode.settings-file=" + folder.resolve("client.yaml");
		try (var first = start(settings)) {
			UiServer server = first.getBean(UiServer.class);
			await().atMost(WAIT).until(() -> server.port() > 0);
			try (var second = start(settings)) {
				RecordingExit exit = second.getBean(RecordingExit.class);
				await().atMost(WAIT).until(() -> exit.code().isPresent());
				assertThat(exit.code()).contains(0);
				assertThat(second.getBean(UiServer.class).port()).isEqualTo(-1);
			}
			assertThat(first.getBean(RecordingExit.class).code()).isEmpty();
		}
	}

	@Test
	void aPortInUseStopsTheClient() {
		try (var first = start("--bestnode.settings-file=" + folder.resolve("a/client.yaml"))) {
			UiServer server = first.getBean(UiServer.class);
			await().atMost(WAIT).until(() -> server.port() > 0);
			try (var second = start("--bestnode.settings-file=" + folder.resolve("b/client.yaml"),
					"--bestnode.ui.port=" + server.port())) {
				RecordingExit exit = second.getBean(RecordingExit.class);
				await().atMost(WAIT).until(() -> exit.code().isPresent());
				assertThat(exit.code()).contains(1);
			}
		}
	}

	@Test
	void beyondLoopbackItAnswersToTheMachinesAddressesAndTheAllowedNames() {
		Optional<String> address = siteAddress();
		try (var context = start("--bestnode.settings-file=" + folder.resolve("client.yaml"), "--bestnode.ui.address=0.0.0.0",
				"--bestnode.ui.allowed-hosts=bestnode-client.example")) {
			UiServer server = context.getBean(UiServer.class);
			await().atMost(WAIT).until(() -> server.port() > 0);
			UiAccess access = server.access();
			await().atMost(WAIT).until(() -> access.allowedHost("bestnode-client.example:" + server.port()));
			var client = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + server.port()).build();
			String cookie = client.get().uri("/?key=" + server.key()).exchange().expectStatus().isSeeOther()
				.returnResult(Void.class).getResponseCookies().getFirst(UiAccess.cookie(server.port())).getValue();
			// beyond loopback the key is needed from every address, loopback included
			client.get().uri("/api/ping").exchange().expectStatus().isUnauthorized();
			client.get().uri("/").exchange().expectStatus().isUnauthorized().expectBody(String.class)
				.value(body -> assertThat(body).contains("has not been let in"));
			client.get().uri("/api/ping").cookie(UiAccess.cookie(server.port()), "forged").exchange().expectStatus()
				.isUnauthorized();

			client.get().uri("/api/ping").cookie(UiAccess.cookie(server.port()), cookie)
				.header(HttpHeaders.HOST, "bestnode-client.example:" + server.port()).exchange().expectStatus().isNoContent();
			client.get().uri("/api/ping").cookie(UiAccess.cookie(server.port()), cookie)
				.header(HttpHeaders.HOST, "rebound.example:" + server.port()).exchange().expectStatus().isForbidden();
			address.ifPresent(found -> WebTestClient.bindToServer().baseUrl("http://" + found + ":" + server.port()).build()
				.get().uri("/api/ping").cookie(UiAccess.cookie(server.port()), cookie).exchange().expectStatus().isNoContent());

			for (int i = 0; i < UiAccess.WRONG_KEYS_ALLOWED; i++) {
				client.get().uri("/?key=wrong").exchange().expectStatus().isUnauthorized();
			}
			client.get().uri("/?key=" + server.key()).exchange().expectStatus().isEqualTo(429);
		}
	}

	private static ConfigurableApplicationContext start(String... arguments) {
		return new SpringApplicationBuilder(BestNodeClientApplication.class, RecordingExit.Config.class).run(arguments);
	}

	/** An address of this machine other than loopback, if it has one. */
	private static Optional<String> siteAddress() {
		try {
			for (NetworkInterface face : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (face.isUp() && !face.isLoopback()) {
					for (InetAddress address : Collections.list(face.getInetAddresses())) {
						if (address instanceof java.net.Inet4Address) {
							return Optional.of(address.getHostAddress());
						}
					}
				}
			}
		}
		catch (SocketException ex) {
			return Optional.empty();
		}
		return Optional.empty();
	}
}
