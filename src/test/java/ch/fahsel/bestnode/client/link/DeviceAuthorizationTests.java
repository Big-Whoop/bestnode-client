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
}
