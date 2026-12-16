package ch.fahsel.bestnode.client.reactive;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR 1010: the AppImage's jlink runtime has every module dbus-java loads by name, else neither the tray icon nor the
 * desktop portal reaches the session bus (the AppImage up to 0.11.0 lacked {@code jdk.security.auth}).
 */
class ReleaseModulesTests {

	@Test
	void theReleaseRuntimeHasWhatDBusNeeds() throws IOException {
		assertThat(releaseModules()).containsAll(DBusRuntime.MODULES);
	}

	@Test
	void dbusRuntimeNamesTheModulesOfTheClassesDBusJavaLoads() throws ClassNotFoundException {
		// SASL EXTERNAL's user id
		assertThat(DBusRuntime.MODULES)
			.contains(Class.forName("com.sun.security.auth.module.UnixSystem").getModule().getName());
		// the peer credentials of the Unix socket
		assertThat(DBusRuntime.MODULES).contains(Class.forName("jdk.net.ExtendedSocketOptions").getModule().getName());
	}

	private static List<String> releaseModules() throws IOException {
		String line = Files.readAllLines(Path.of(".github/workflows/release.yml")).stream()
			.map(String::strip)
			.filter(text -> text.startsWith("MODULES:"))
			.findFirst()
			.orElseThrow();
		return Arrays.stream(line.substring("MODULES:".length()).split(",")).map(String::strip).toList();
	}
}
