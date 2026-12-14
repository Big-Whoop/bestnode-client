package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** F25: the shared libraries a catalogue build needs are looked up as the dynamic linker would find them. */
class LocalMachineLibrariesTests {

	@Test
	void findsTheCLibraryAndNamesOneThatIsMissing() {
		try (LocalMachine machine = new LocalMachine()) {
			List<String> missing = machine.missingLibraries(List.of("libc.so.6", "libbestnode-missing.so.7"))
				.block(Duration.ofSeconds(10));
			if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux")) {
				assertThat(missing).containsExactly("libbestnode-missing.so.7");
			}
			else {
				assertThat(missing).isEmpty();
			}
			assertThat(machine.missingLibraries(List.of()).block(Duration.ofSeconds(10))).isEmpty();
		}
	}
}
