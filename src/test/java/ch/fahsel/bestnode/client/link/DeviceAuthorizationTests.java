package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;

/** The site a device authorization goes to: the origin of the server's WebSocket URL (F05). */
class DeviceAuthorizationTests {

	@Test
	void asksTheSiteOfTheWebSocketUrl() {
		assertThat(DeviceAuthorization.originOf(URI.create("wss://bestnode.example.org/ws/client")))
			.isEqualTo(URI.create("https://bestnode.example.org/"));
		assertThat(DeviceAuthorization.originOf(URI.create("ws://localhost:8080/ws/client")))
			.isEqualTo(URI.create("http://localhost:8080/"));
		assertThat(DeviceAuthorization.originOf(URI.create("ws://[::1]:9000/ws/client")))
			.isEqualTo(URI.create("http://[::1]:9000/"));
	}

	@Test
	void acceptsOnlyWebPagesToOpen() {
		assertThat(DeviceAuthorization.webPage("https://bestnode.example.org/connect?code=ABCD-EFGH")).isTrue();
		assertThat(DeviceAuthorization.webPage("http://localhost:8080/connect")).isTrue();
		assertThat(DeviceAuthorization.webPage("javascript:alert(1)")).isFalse();
		assertThat(DeviceAuthorization.webPage("file:///etc/passwd")).isFalse();
		assertThat(DeviceAuthorization.webPage("not a url")).isFalse();
		assertThat(DeviceAuthorization.webPage(null)).isFalse();
	}
}
