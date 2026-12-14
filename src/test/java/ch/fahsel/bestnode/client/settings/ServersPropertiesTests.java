package ch.fahsel.bestnode.client.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The servers' configuration: a URL naming only the site gets the server's client endpoint. */
class ServersPropertiesTests {

	private static URI url(String url) {
		return new ServersProperties.Server("play", URI.create(url), "ryzen", null, Duration.ofSeconds(10)).url();
	}

	@Test
	void aSiteGetsTheClientEndpoint() {
		assertThat(url("wss://play.bestnode.org")).hasToString("wss://play.bestnode.org/ws/client");
		assertThat(url("wss://play.bestnode.org/")).hasToString("wss://play.bestnode.org/ws/client");
		assertThat(url("ws://ryzen:8080")).hasToString("ws://ryzen:8080/ws/client");
	}

	@Test
	void aPathIsKept() {
		assertThat(url("wss://play.bestnode.org/ws/client")).hasToString("wss://play.bestnode.org/ws/client");
		assertThat(url("wss://x.org/bestnode/ws/client")).hasToString("wss://x.org/bestnode/ws/client");
	}

	@Test
	void aUrlWithoutHostIsLeftForTheCheck() {
		assertThat(url("wss:///")).hasToString("wss:///");
	}
}
