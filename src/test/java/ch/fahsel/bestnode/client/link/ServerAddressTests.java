package ch.fahsel.bestnode.client.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;

class ServerAddressTests {

	private static final URI WWW = URI.create("wss://www.bestnode.org/ws/client");

	@Test
	void followsAPermanentRedirectFromWwwToAnotherHostOfTheSite() {
		assertThat(ServerAddress.movedTo(WWW, 301, "https://play.bestnode.org/"))
			.contains(URI.create("wss://play.bestnode.org/ws/client"));
		assertThat(ServerAddress.movedTo(WWW, 308, "https://play.bestnode.org/ws/client"))
			.contains(URI.create("wss://play.bestnode.org/ws/client"));
		assertThat(ServerAddress.movedTo(URI.create("wss://bestnode.org/ws/client"), 301, "https://play.bestnode.org/"))
			.contains(URI.create("wss://play.bestnode.org/ws/client"));
	}

	@Test
	void keepsThePathAndTakesThePort() {
		assertThat(ServerAddress.movedTo(URI.create("wss://bestnode.org/chess/ws/client"), 301,
				"https://play.bestnode.org:8443/"))
			.contains(URI.create("wss://play.bestnode.org:8443/chess/ws/client"));
		assertThat(ServerAddress.movedTo(URI.create("ws://127.0.0.1:8080/ws/client"), 308, "http://127.0.0.1:9090/"))
			.contains(URI.create("ws://127.0.0.1:9090/ws/client"));
	}

	@Test
	void resolvesARelativeLocationAgainstTheSite() {
		assertThat(ServerAddress.movedTo(URI.create("ws://bestnode.org/ws/client"), 301, "https://bestnode.org/x"))
			.contains(URI.create("wss://bestnode.org/ws/client"));
		assertThat(ServerAddress.movedTo(WWW, 301, "/somewhere")).isEmpty();
	}

	@Test
	void ignoresTemporaryRedirectsAndOtherAnswers() {
		assertThat(ServerAddress.movedTo(WWW, 302, "https://play.bestnode.org/")).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 307, "https://play.bestnode.org/")).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 200, null)).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 301, null)).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 301, " ")).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 301, "https://play bestnode")).isEmpty();
	}

	@Test
	void neverLeavesTheSiteNorDropsTls() {
		assertThat(ServerAddress.movedTo(WWW, 301, "https://bestnode.example/")).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 301, "https://evilbestnode.org/")).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 301, "http://play.bestnode.org/")).isEmpty();
		assertThat(ServerAddress.movedTo(WWW, 301, "ftp://play.bestnode.org/")).isEmpty();
		assertThat(ServerAddress.movedTo(URI.create("wss://play.bestnode.org/ws/client"), 301,
				"https://www.bestnode.org/"))
			.isEmpty();
	}

	@Test
	void sameSiteIsTheHostWithoutWwwAndWhatIsBelowIt() {
		assertThat(ServerAddress.sameSite("www.bestnode.org", "bestnode.org")).isTrue();
		assertThat(ServerAddress.sameSite("WWW.BestNode.org", "play.bestnode.org")).isTrue();
		assertThat(ServerAddress.sameSite("bestnode.org", "play.bestnode.org")).isTrue();
		assertThat(ServerAddress.sameSite("play.bestnode.org", "play.bestnode.org")).isTrue();
		assertThat(ServerAddress.sameSite("play.bestnode.org", "bestnode.org")).isFalse();
		assertThat(ServerAddress.sameSite("bestnode.org", "notbestnode.org")).isFalse();
		assertThat(ServerAddress.sameSite(null, "bestnode.org")).isFalse();
		assertThat(ServerAddress.sameSite("127.0.0.1", "x.127.0.0.1")).isFalse();
		assertThat(ServerAddress.sameSite("localhost", "x.localhost")).isFalse();
		assertThat(ServerAddress.sameSite("127.0.0.1", "127.0.0.1")).isTrue();
	}
}
