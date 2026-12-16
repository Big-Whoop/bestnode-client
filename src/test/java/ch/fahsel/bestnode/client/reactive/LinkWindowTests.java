package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import reactor.test.StepVerifier;

/** ADR 1010: the window with the web UI's address shows only where a display is. */
class LinkWindowTests {

	@Test
	@EnabledOnOs(OS.LINUX)
	void withoutADisplayOnLinuxNoWindowIsShown() {
		try (LinkWindow window = new LinkWindow(Map.of())) {
			assertThat(window.display()).isFalse();
			StepVerifier.create(window.show(URI.create("http://localhost:8357/"))).expectNext(false).verifyComplete();
		}
	}

	@Test
	@EnabledOnOs(OS.LINUX)
	void aBlankDisplayIsNone() {
		try (LinkWindow window = new LinkWindow(Map.of("DISPLAY", " ", "WAYLAND_DISPLAY", ""))) {
			assertThat(window.display()).isFalse();
		}
	}
}
